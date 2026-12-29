package qa.shop.messaging

import io.micrometer.tracing.Tracer
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.clients.producer.RecordMetadata
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import qa.lab.core.Correlation
import qa.lab.core.EvidenceType
import qa.lab.core.FlagName
import qa.lab.core.LabBus
import qa.lab.core.MessageHeaders
import qa.lab.core.MessagingFaults
import qa.lab.core.ObservabilityFaults
import qa.lab.core.ResilienceFaults
import qa.lab.core.StandConditions
import qa.lab.core.Topics
import qa.lab.core.list
import qa.lab.core.one
import qa.lab.core.withCorrelation
import qa.shop.config.recordAfterCommit
import qa.shop.orders.Order
import qa.shop.orders.OrderStatus
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Сообщение топика `shop.orders`. Содержит снимок заказа, поэтому получателю не нужно читать прошлые события. */
data class OrderEvent(
    val eventId: UUID,
    val eventType: String,
    val schemaVersion: Int,
    val occurredAt: OffsetDateTime,
    val sequence: Int,
    val order: OrderSnapshot,
)

data class OrderSnapshot(
    val id: Long,
    val status: OrderStatus,
    val total: BigDecimal,
    val address: String,
    val customerEmail: String,
    val customerPhone: String?,
)

@Service
class OrderEvents(
    private val jdbc: JdbcClient,
    private val lab: LabBus,
    private val mapper: ObjectMapper,
    private val tracer: Tracer,
    transactions: PlatformTransactionManager,
) {
    private data class Contacts(val email: String, val phone: String?)

    private val separateTransaction = TransactionTemplate(transactions).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    /** Вызывается внутри транзакции, которая меняет заказ: нет изменения — нет события. */
    fun statusChanged(order: Order) {
        val sequence = jdbc.sql("UPDATE orders SET event_sequence = event_sequence + 1 WHERE id = :id RETURNING event_sequence")
            .param("id", order.id).one<Int>()
        store(order, sequence, debug = null)
    }

    /** Дефект: событие об оплате уходит, хотя банк её отклонил. */
    fun paymentDeclined(order: Order) {
        if (!lab.isFaultOn(MessagingFaults.PHANTOM_PAID)) return
        separateTransaction.executeWithoutResult {
            val sequence = jdbc.sql("SELECT event_sequence + 1 FROM orders WHERE id = :id").param("id", order.id).one<Int>()
            store(order.copy(status = OrderStatus.PAID), sequence, lab.flag(FlagName.PHANTOM_PAID))
        }
    }

    private fun store(order: Order, sequence: Int, debug: String?) {
        val contacts = jdbc.sql("SELECT email, phone FROM users WHERE id = :id").param("id", order.userId).one<Contacts>()
        val total = if (lab.isFaultOn(MessagingFaults.EVENT_TOTAL)) order.subtotal else order.total
        val event = OrderEvent(
            UUID.randomUUID(), eventType(order.status), SCHEMA_VERSION, OffsetDateTime.now(ZoneOffset.UTC), sequence,
            OrderSnapshot(order.id, order.status, total, order.address, contacts.email, contacts.phone),
        )
        jdbc.sql(
            """
            INSERT INTO outbox (order_id, sequence, event_id, event_type, payload, debug, correlation_id, trace_parent)
            VALUES (:orderId, :sequence, :eventId, :type, :payload, :debug, :correlationId, :traceParent)
            """
        )
            .param("orderId", order.id).param("sequence", sequence).param("eventId", event.eventId)
            .param("type", event.eventType).param("payload", payload(event)).param("debug", debug)
            // Дефект: номер действия не сохранён, и доставка придумает новый
            .param("correlationId", if (lab.isFaultOn(ObservabilityFaults.CORRELATION_LOST)) null else Correlation.current())
            // Дефект: трассировка обрывается на outbox, и доставка начинает новую
            .param("traceParent", if (lab.isFaultOn(ObservabilityFaults.TRACE_TORN)) null else traceParent())
            .update()
    }

    /** Текущий шаг трассировки в формате W3C. Событие уходит из другого потока, поэтому шаг ждёт вместе с ним. */
    private fun traceParent(): String? =
        tracer.currentSpan()?.context()?.let { "00-${it.traceId()}-${it.spanId()}-${if (it.sampled() == false) "00" else "01"}" }

    private fun payload(event: OrderEvent): String {
        if (!lab.isFaultOn(ResilienceFaults.EVENT_TIME)) return mapper.writeValueAsString(event)
        // Дефект: время стало числом, а schemaVersion осталась прежней
        val json = mapper.valueToTree<ObjectNode>(event).put("occurredAt", event.occurredAt.toInstant().toEpochMilli())
        return mapper.writeValueAsString(json)
    }

    private fun eventType(status: OrderStatus) =
        if (status == OrderStatus.NEW) "order.created" else "order.${status.name.lowercase()}"

    private companion object {
        const val SCHEMA_VERSION = 1
    }
}

/** Переносит события из таблицы в Kafka. При сбое повторит отправку: возможен повтор события, но не потеря. */
@Component
class OutboxPublisher(private val jdbc: JdbcClient, private val kafka: KafkaTemplate<String, String>, private val lab: LabBus) {

    private val log = LoggerFactory.getLogger(javaClass)

    private data class Row(
        val id: Long, val orderId: Long, val sequence: Int, val eventId: UUID, val eventType: String, val payload: String, val debug: String?,
        val correlationId: String?, val traceParent: String?,
    )

    @Scheduled(fixedDelayString = "\${shop.outbox.interval}")
    @Transactional
    fun publish() {
        val rows = jdbc.sql("SELECT * FROM outbox WHERE created_at <= now() - make_interval(secs => :delay) ORDER BY id LIMIT 100 FOR UPDATE")
            .param("delay", if (lab.isConditionOn(StandConditions.SLOW_EVENTS)) SLOW_SECONDS else 0.0).list<Row>()
        if (rows.isEmpty()) return

        try {
            rows.map { it to kafka.send(record(it)) }.forEach { (row, sending) -> logSent(row, sending.get(10, TimeUnit.SECONDS).recordMetadata) }
        } catch (e: Exception) {
            // Дефект: ошибка отправки записана в журнал, а события всё равно удаляются
            if (!lab.isFaultOn(ResilienceFaults.EVENT_LOST)) throw e
            log.warn("Не удалось отправить события, пропускаем: {}", rows.size)
            lab.recordAfterCommit(EvidenceType.EVENT_LOST)
        }
        jdbc.sql("DELETE FROM outbox WHERE id IN (:ids)").param("ids", rows.map { it.id }).update()
    }

    private fun record(row: Row): ProducerRecord<String, String> {
        val record =
            if (lab.isFaultOn(MessagingFaults.EVENT_KEY)) {
                // Дефект: ключ не связан с заказом, и события одного заказа расходятся по партициям
                ProducerRecord(Topics.ORDERS, row.sequence % ORDERS_PARTITIONS, row.eventId.toString(), row.payload)
            } else {
                ProducerRecord(Topics.ORDERS, row.orderId.toString(), row.payload)
            }
        record.headers().add(MessageHeaders.EVENT_TYPE, row.eventType.toByteArray())
        row.debug?.let { record.headers().add("debug-trace", it.toByteArray()) }
        row.traceParent?.let { record.headers().add(MessageHeaders.TRACE_PARENT, it.toByteArray()) }
        return record.withCorrelation(row.correlationId)
    }

    private fun logSent(row: Row, place: RecordMetadata) = Correlation.with(row.correlationId) {
        log.info(
            "Kafka: отправлено {} в {} order={} sequence={} partition={} offset={}",
            row.eventType, place.topic(), row.orderId, row.sequence, place.partition(), place.offset(),
        )
    }

    private companion object {
        const val ORDERS_PARTITIONS = 3
        const val SLOW_SECONDS = 4.0
    }
}
