package qa.delivery

import io.swagger.v3.oas.annotations.tags.Tag
import org.slf4j.LoggerFactory
import org.springframework.amqp.core.Message
import org.springframework.amqp.rabbit.annotation.RabbitListener
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import qa.lab.core.Correlation
import qa.lab.core.EvidenceType
import qa.lab.core.LabBus
import qa.lab.core.MessageHeaders
import qa.lab.core.MessagingFaults
import qa.lab.core.Rabbit
import qa.lab.core.WorldGuard
import qa.lab.core.list
import qa.lab.core.one
import tools.jackson.core.JacksonException
import tools.jackson.databind.ObjectMapper
import java.time.OffsetDateTime

/** Сообщение обменника `notifications`. */
data class Notification(
    val notificationId: String?, val channel: String?, val recipient: String?, val text: String?, val orderId: Long? = null,
)

data class SentNotification(
    val notificationId: String, val channel: String, val recipient: String, val orderId: Long?, val text: String,
    val attempts: Int, val sentAt: OffsetDateTime,
)

/** Решает, кому и что написать, и кладёт сообщения в RabbitMQ. */
@Component
class NotificationSender(private val rabbit: RabbitSender, private val lab: LabBus) {

    fun orderChanged(event: OrderEvent) {
        val order = event.order
        val text = when (event.eventType) {
            "order.created" -> "Заказ ${order.id} принят. Сумма ${order.total} ₽"
            "order.paid" -> "Заказ ${order.id} оплачен"
            "order.shipped" -> "Заказ ${order.id} передан курьеру"
            "order.delivered" -> "Заказ ${order.id} доставлен"
            "order.cancelled" -> "Заказ ${order.id} отменён"
            else -> return
        }
        send(event, "email", order.customerEmail, text)
        if (event.eventType == "order.shipped" && order.customerPhone != null) send(event, "sms", order.customerPhone, text)
    }

    private fun send(event: OrderEvent, channel: String, recipient: String, text: String) {
        // Идентификатор зависит только от события: повторная отправка узнаётся как та же самая
        val id = "${event.eventId}:$channel"
        // Дефект: для отмены опечатка в ключе, и обменник молча выбрасывает сообщение
        val typo = event.eventType == "order.cancelled" && lab.isFaultOn(MessagingFaults.NOTIFY_UNROUTABLE)
        val routingKey = "${if (typo) "mail" else channel}.${event.eventType.replace('.', '-')}"
        rabbit.publish(Rabbit.NOTIFICATIONS, routingKey, id, Notification(id, channel, recipient, text, event.order.id))
    }
}

@Repository
class NotificationRepository(private val jdbc: JdbcClient) {

    fun isSent(id: String): Boolean =
        jdbc.sql("SELECT count(*) FROM notifications WHERE notification_id = :id").param("id", id).one<Long>() > 0

    fun save(n: Notification, attempts: Int) {
        jdbc.sql(
            """
            INSERT INTO notifications (notification_id, channel, recipient, order_id, text, attempts)
            VALUES (:id, :channel, :recipient, :orderId, :text, :attempts)
            """
        )
            .param("id", n.notificationId).param("channel", n.channel).param("recipient", n.recipient)
            .param("orderId", n.orderId).param("text", n.text).param("attempts", attempts)
            .update()
    }

    fun search(recipient: String?, orderId: Long?): List<SentNotification> =
        jdbc.sql(
            """
            SELECT * FROM notifications
             WHERE (:recipient::text IS NULL OR recipient = :recipient) AND (:orderId::bigint IS NULL OR order_id = :orderId)
             ORDER BY id DESC LIMIT 200
            """
        ).param("recipient", recipient).param("orderId", orderId).list<SentNotification>()
}

/** «Почтовый шлюз» стенда. Адреса на двух особых доменах позволяют вызвать сбой по желанию. */
@Component
class Gateway {
    fun deliver(notification: Notification, attempt: Int): Boolean = when (notification.recipient!!.substringAfter('@')) {
        "bounce.qa.local" -> false
        "flaky.qa.local" -> attempt >= 3
        else -> true
    }
}

@Component
class NotificationListener(
    private val notifications: NotificationRepository,
    private val gateway: Gateway,
    private val rabbit: RabbitSender,
    private val mapper: ObjectMapper,
    private val lab: LabBus,
    private val guard: WorldGuard,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @RabbitListener(queues = [Rabbit.EMAIL_QUEUE, Rabbit.SMS_QUEUE], concurrency = "1")
    @Transactional
    fun receive(message: Message) {
        Correlation.with(message.correlationId()) { handle(message) }
    }

    private fun handle(message: Message) {
        if (!guard.enter(message.world())) return
        val notification = parse(message)
            ?: return rabbit.deadLetter(
                Rabbit.NOTIFICATIONS_DLQ, message, "MALFORMED_MESSAGE", "Нужны notificationId, channel, recipient и text",
            )
        if (notifications.isSent(notification.notificationId!!) && !lab.isFaultOn(MessagingFaults.NOTIFY_DUPLICATE)) return

        val attempt = ((message.messageProperties.headers[MessageHeaders.ATTEMPT] as? Number)?.toInt() ?: 0) + 1
        val delivered = gateway.deliver(notification, attempt)
        log.info(
            "Уведомление {} channel={} order={} message={} попытка={}",
            if (delivered) "отправлено" else "не принято шлюзом", notification.channel, notification.orderId, notification.notificationId, attempt,
        )
        when {
            delivered -> notifications.save(notification, attempt)
            attempt < MAX_ATTEMPTS -> {
                message.messageProperties.setHeader(MessageHeaders.ATTEMPT, attempt)
                rabbit.forward(Rabbit.RETRY_EXCHANGE, message)
            }
            // Дефект: последняя неудача просто подтверждается, сообщение исчезает бесследно
            lab.isFaultOn(MessagingFaults.NOTIFY_NO_DEAD_LETTER) -> lab.recordEvidence(EvidenceType.NOTIFICATION_LOST)
            else -> rabbit.deadLetter(Rabbit.NOTIFICATIONS_DLQ, message, "DELIVERY_FAILED", "Не доставлено за $MAX_ATTEMPTS попытки")
        }
    }

    private fun parse(message: Message): Notification? = try {
        mapper.readValue(message.body, Notification::class.java)
            .takeIf { n -> listOf(n.notificationId, n.channel, n.recipient, n.text).none { it.isNullOrBlank() } }
    } catch (_: JacksonException) {
        null
    }

    private companion object {
        const val MAX_ATTEMPTS = 3
    }
}

@RestController
@RequestMapping("/api/v1/notifications")
@Tag(name = "Уведомления")
class NotificationController(private val notifications: NotificationRepository) {

    @GetMapping
    fun search(@RequestParam(required = false) recipient: String?, @RequestParam(required = false) orderId: Long?) =
        notifications.search(recipient, orderId)
}
