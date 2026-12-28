package qa.shop.messaging

import org.apache.kafka.clients.consumer.ConsumerRecord
import org.slf4j.LoggerFactory
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import qa.lab.core.Correlation
import qa.lab.core.Topics
import qa.lab.core.WorldGuard
import qa.lab.core.correlationId
import qa.shop.orders.OrderService
import tools.jackson.core.JacksonException
import tools.jackson.databind.ObjectMapper

/** Сервис доставки сообщает, что курьер отдал заказ. */
@Component
class DeliveryEvents(private val orders: OrderService, private val mapper: ObjectMapper, private val guard: WorldGuard) {

    private data class DeliveryEvent(val eventType: String?, val orderId: Long?)

    private val log = LoggerFactory.getLogger(javaClass)

    @KafkaListener(topics = [Topics.DELIVERY_EVENTS], groupId = "shop-deliveries")
    @Transactional
    fun receive(record: ConsumerRecord<String, String?>) {
        Correlation.with(record.correlationId()) { handle(record) }
    }

    private fun handle(record: ConsumerRecord<String, String?>) {
        if (!guard.enter(record.timestamp())) return
        val event = try {
            mapper.readValue(record.value().orEmpty(), DeliveryEvent::class.java)
        } catch (e: JacksonException) {
            log.warn("Пропускаем нечитаемое событие доставки, offset {}", record.offset())
            return
        }
        log.info("Kafka: получено {} из {} order={} offset={}", event.eventType, record.topic(), event.orderId, record.offset())
        if (event.eventType == "delivery.completed" && event.orderId != null) orders.completeDelivery(event.orderId)
    }
}
