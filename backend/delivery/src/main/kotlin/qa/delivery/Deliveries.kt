package qa.delivery

import io.micrometer.observation.Observation
import io.micrometer.observation.ObservationRegistry
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.clients.producer.ProducerRecord
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.stereotype.Component
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import io.swagger.v3.oas.annotations.tags.Tag
import qa.lab.core.Correlation
import qa.lab.core.EvidenceType
import qa.lab.core.LabBus
import qa.lab.core.MessageHeaders
import qa.lab.core.MessagingFaults
import qa.lab.core.ObservabilityFaults
import qa.lab.core.Rabbit
import qa.lab.core.RealtimeFaults
import qa.lab.core.ResilienceFaults
import qa.lab.core.Topics
import qa.lab.core.WorldGuard
import qa.lab.core.correlationId
import qa.lab.core.list
import qa.lab.core.one
import qa.lab.core.oneOrNull
import qa.lab.core.withCorrelation
import tools.jackson.core.JacksonException
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Порядок важен: по нему видно, что доставка «поехала назад». */
enum class DeliveryStatus { AWAITING_PAYMENT, PREPARING, IN_TRANSIT, DELIVERED, CANCELLED }

data class Delivery(
    val orderId: Long,
    val status: DeliveryStatus,
    val address: String,
    val lastSequence: Int,
    val taskId: UUID?,
    val updatedAt: OffsetDateTime,
)

/** Событие магазина. Сервис описывает только те поля, которые ему нужны, остальные пропускает. */
data class OrderEvent(val eventId: UUID, val eventType: String, val sequence: Int, val order: OrderSnapshot)

data class OrderSnapshot(
    val id: Long, val total: BigDecimal, val address: String, val customerEmail: String, val customerPhone: String?,
)

/** Задача в очереди `courier.tasks`. */
data class CourierTask(val taskId: UUID, val orderId: Long, val address: String)

@Repository
class DeliveryRepository(private val jdbc: JdbcClient) {

    fun find(orderId: Long): Delivery? =
        jdbc.sql("SELECT * FROM deliveries WHERE order_id = :id").param("id", orderId).oneOrNull<Delivery>()

    fun findByStatus(status: DeliveryStatus?): List<Delivery> =
        jdbc.sql("SELECT * FROM deliveries WHERE :status::text IS NULL OR status = :status ORDER BY updated_at DESC, order_id DESC LIMIT 200")
            .param("status", status?.name).list<Delivery>()

    /** Сколько доставок уехало раньше этой и ещё в пути. */
    fun countAhead(orderId: Long): Int =
        jdbc.sql("SELECT count(*) FROM deliveries WHERE status = 'IN_TRANSIT' AND order_id < :id").param("id", orderId).one<Int>()

    fun findByTask(taskId: UUID): Delivery? =
        jdbc.sql("SELECT * FROM deliveries WHERE task_id = :id").param("id", taskId).oneOrNull<Delivery>()

    fun save(orderId: Long, status: DeliveryStatus, address: String, sequence: Int) {
        jdbc.sql(
            """
            INSERT INTO deliveries (order_id, status, address, last_sequence) VALUES (:id, :status, :address, :sequence)
            ON CONFLICT (order_id) DO UPDATE
               SET status = excluded.status, address = excluded.address, updated_at = now(),
                   last_sequence = greatest(deliveries.last_sequence, excluded.last_sequence)
            """
        ).param("id", orderId).param("status", status.name).param("address", address).param("sequence", sequence).update()
    }

    fun assignTask(orderId: Long, taskId: UUID) {
        jdbc.sql("UPDATE deliveries SET task_id = :task WHERE order_id = :id").param("task", taskId).param("id", orderId).update()
    }

    /** @return false, если событие уже обработано */
    fun markProcessed(eventId: UUID): Boolean =
        jdbc.sql("INSERT INTO processed_events (event_id) VALUES (:id) ON CONFLICT DO NOTHING").param("id", eventId).update() == 1
}

/** Ведёт доставку по событиям заказа и ставит задачи курьерам. */
@Component
class OrderEventsListener(
    private val deliveries: DeliveryRepository,
    private val notifications: NotificationSender,
    private val rabbit: RabbitSender,
    private val kafka: KafkaTemplate<String, String>,
    private val mapper: ObjectMapper,
    private val lab: LabBus,
    private val guard: WorldGuard,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @KafkaListener(topics = [Topics.ORDERS], groupId = "delivery")
    @Transactional
    fun receive(record: ConsumerRecord<String, String?>) {
        Correlation.with(record.correlationId()) { handle(record) }
    }

    private fun handle(record: ConsumerRecord<String, String?>) {
        if (!guard.enter(record.timestamp())) return
        val event: OrderEvent
        val status: DeliveryStatus
        try {
            event = shortened(mapper.readValue(record.value().orEmpty(), OrderEvent::class.java))
            status = statusFor(event.eventType) ?: return sendToDeadLetters(record, "Неизвестный eventType ${event.eventType}")
        } catch (_: JacksonException) {
            return sendToDeadLetters(record, "Событие не читается")
        }
        log.info(
            "Kafka: получено {} из {} order={} sequence={} partition={} offset={}",
            event.eventType, record.topic(), event.order.id, event.sequence, record.partition(), record.offset(),
        )

        if (!deliveries.markProcessed(event.eventId)) {
            // Дефект: повтор события снова отправляет курьера
            if (status == DeliveryStatus.IN_TRANSIT && lab.isFaultOn(MessagingFaults.DUPLICATE_TASK)) sendCourier(event, UUID.randomUUID())
            return
        }

        val current = deliveries.find(event.order.id)
        if (current != null && event.sequence <= current.lastSequence) {
            if (!lab.isFaultOn(MessagingFaults.STALE_EVENT)) return
            // Дефект: устаревшее событие перезаписывает более новое состояние
            deliveries.save(event.order.id, status, event.order.address, event.sequence)
            if (status < current.status) recordAfterCommit(EvidenceType.DELIVERY_ROLLED_BACK)
            return
        }

        deliveries.save(event.order.id, status, event.order.address, event.sequence)
        log.info("Статус доставки изменён order={} {} -> {}", event.order.id, current?.status, status)
        if (status == DeliveryStatus.IN_TRANSIT) sendCourier(event, event.eventId)
        notifications.orderChanged(event)
    }

    private fun sendCourier(event: OrderEvent, taskId: UUID) {
        deliveries.assignTask(event.order.id, taskId)
        val task = CourierTask(taskId, event.order.id, event.order.address)
        rabbit.publish(Rabbit.COURIER, Rabbit.TASK_KEY, taskId.toString(), task)
    }

    /** Дефект: в магазине адрес до 300 символов, а здесь поле рассчитали на 100. */
    private fun shortened(event: OrderEvent): OrderEvent {
        if (event.order.address.length <= FAULTY_LIMIT || !lab.isFaultOn(RealtimeFaults.ADDRESS_TRUNCATED)) return event
        if (event.eventType == "order.shipped") recordAfterCommit(EvidenceType.ADDRESS_TRUNCATED)
        return event.copy(order = event.order.copy(address = event.order.address.take(FAULTY_LIMIT)))
    }

    private fun statusFor(eventType: String): DeliveryStatus? = when (eventType) {
        "order.created" -> DeliveryStatus.AWAITING_PAYMENT
        "order.paid", "order.assembling" -> DeliveryStatus.PREPARING
        "order.shipped" -> DeliveryStatus.IN_TRANSIT
        "order.delivered" -> DeliveryStatus.DELIVERED
        "order.cancelled" -> DeliveryStatus.CANCELLED
        else -> null
    }

    private fun sendToDeadLetters(record: ConsumerRecord<String, String?>, reason: String) {
        val copy = ProducerRecord<String, String>(Topics.ORDERS_DLT, record.key(), record.value())
        copy.headers()
            .add(MessageHeaders.ERROR_CODE, "MALFORMED_MESSAGE".toByteArray())
            .add(MessageHeaders.ERROR_MESSAGE, reason.toByteArray())
        kafka.send(copy.withCorrelation()).get(10, TimeUnit.SECONDS)
        log.info("Kafka: событие отправлено в {} причина: {}", Topics.ORDERS_DLT, reason)
    }

    private fun recordAfterCommit(type: String) {
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCommit() = lab.recordEvidence(type)
        })
    }

    private companion object {
        const val FAULTY_LIMIT = 100
    }
}

data class DeliveryResponse(
    val orderId: Long, val status: DeliveryStatus, val address: String, val lastSequence: Int, val courierTaskId: UUID?, val updatedAt: OffsetDateTime,
    /** Есть только у одной доставки, в списке — null. */
    val ahead: Int? = null,
) {
    constructor(d: Delivery, ahead: Int? = null) : this(d.orderId, d.status, d.address, d.lastSequence, d.taskId, d.updatedAt, ahead)
}

@RestController
@RequestMapping("/api/v1/deliveries")
@Tag(name = "Доставки")
class DeliveryController(
    private val deliveries: DeliveryRepository,
    private val lab: LabBus,
    private val observations: ObservationRegistry,
) {

    @GetMapping
    fun search(@RequestParam(required = false) status: DeliveryStatus?): List<DeliveryResponse> =
        deliveries.findByStatus(status).map { DeliveryResponse(it) }

    @GetMapping("/{orderId}")
    fun get(@PathVariable orderId: Long): ResponseEntity<DeliveryResponse> {
        val delivery = step("delivery.find") { deliveries.find(orderId) }
        if (delivery != null) {
            val ahead = step("courier.queue") {
                // Дефект: шаг, на который никто не думает, занимает почти всё время ответа
                if (lab.isFaultOn(ObservabilityFaults.SLOW_STEP)) Thread.sleep(SLOW_STEP_MS)
                deliveries.countAhead(orderId)
            }
            return ResponseEntity.ok(DeliveryResponse(delivery, ahead))
        }
        // Дефект: «не найдено» выглядит как успех с пустым телом
        if (lab.isFaultOn(ResilienceFaults.MISSING_DELIVERY)) return ResponseEntity.ok().build()
        throw ResponseStatusException(HttpStatus.NOT_FOUND, "Доставки по заказу $orderId нет")
    }

    /** Шаг виден в трассировке и в метриках под именем [name]. */
    private fun <T> step(name: String, action: () -> T): T {
        val observation = Observation.start(name, observations)
        try {
            return observation.openScope().use { action() }
        } finally {
            observation.stop()
        }
    }

    private companion object {
        const val SLOW_STEP_MS = 600L
    }
}
