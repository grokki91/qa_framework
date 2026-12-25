package qa.delivery

import org.springframework.amqp.core.Message
import org.springframework.amqp.rabbit.annotation.RabbitListener
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import qa.lab.core.LabBus
import qa.lab.core.MessagingFaults
import qa.lab.core.Rabbit
import qa.lab.core.Topics
import qa.lab.core.WorldGuard
import tools.jackson.core.JacksonException
import tools.jackson.databind.ObjectMapper
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Сообщение для магазина в топике `delivery.events`. */
data class DeliveryEvent(val eventId: UUID, val eventType: String, val orderId: Long)

/** Принимает ответы курьеров из очереди `courier.results`. */
@Component
class CourierResults(
    private val deliveries: DeliveryRepository,
    private val rabbit: RabbitSender,
    private val kafka: KafkaTemplate<String, String>,
    private val mapper: ObjectMapper,
    private val lab: LabBus,
    private val guard: WorldGuard,
) {
    private data class Result(val taskId: UUID?, val status: String?, val orderId: Long?)

    @RabbitListener(queues = [Rabbit.RESULTS_QUEUE])
    @Transactional
    fun receive(message: Message) {
        if (!guard.enter(message.world())) return
        val result = try {
            mapper.readValue(message.body, Result::class.java)
        } catch (_: JacksonException) {
            null
        }
        if (result?.taskId == null || result.status != "DELIVERED") {
            return rabbit.deadLetter(Rabbit.RESULTS_DLQ, message, "MALFORMED_MESSAGE", "Нужны taskId и status = DELIVERED")
        }

        val orderId = deliveries.findByTask(result.taskId)?.orderId
            // Дефект: если задачи нет, сервис верит номеру заказа из сообщения
            ?: result.orderId?.takeIf { lab.isFaultOn(MessagingFaults.COURIER_TRUSTED) }
            ?: return rabbit.deadLetter(Rabbit.RESULTS_DLQ, message, "UNKNOWN_TASK", "Нет задачи ${result.taskId}")

        val event = DeliveryEvent(UUID.randomUUID(), "delivery.completed", orderId)
        kafka.send(Topics.DELIVERY_EVENTS, orderId.toString(), mapper.writeValueAsString(event)).get(10, TimeUnit.SECONDS)
    }
}
