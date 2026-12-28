package qa.delivery

import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import org.apache.kafka.clients.producer.ProducerRecord
import org.slf4j.LoggerFactory
import org.springframework.amqp.AmqpException
import org.springframework.amqp.core.Message
import org.springframework.amqp.rabbit.annotation.RabbitListener
import org.springframework.http.HttpStatus
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import qa.lab.core.Correlation
import qa.lab.core.LabBus
import qa.lab.core.MessagingFaults
import qa.lab.core.Rabbit
import qa.lab.core.Topics
import qa.lab.core.WorldGuard
import qa.lab.core.withCorrelation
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
    private val log = LoggerFactory.getLogger(javaClass)

    private data class Result(val taskId: UUID?, val status: String?, val orderId: Long?)

    @RabbitListener(queues = [Rabbit.RESULTS_QUEUE])
    @Transactional
    fun receive(message: Message) {
        Correlation.with(message.correlationId()) { handle(message) }
    }

    private fun handle(message: Message) {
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
        log.info("RabbitMQ: получен ответ курьера order={} task={}", orderId, result.taskId)

        val event = DeliveryEvent(UUID.randomUUID(), "delivery.completed", orderId)
        val record = ProducerRecord(Topics.DELIVERY_EVENTS, orderId.toString(), mapper.writeValueAsString(event)).withCorrelation()
        val place = kafka.send(record).get(10, TimeUnit.SECONDS).recordMetadata
        log.info("Kafka: отправлено {} в {} order={} offset={}", event.eventType, place.topic(), orderId, place.offset())
    }
}

data class CourierResultRequest(
    @field:NotNull(message = "Укажите taskId") val taskId: UUID?,
    @field:NotBlank(message = "Укажите status") val status: String?,
)

/**
 * Ответ курьера для тех, кто не умеет AMQP: браузер так не может. Сервис только кладёт сообщение в обменник,
 * а верить ли ему, решает [CourierResults], как и для любого другого отправителя.
 */
@RestController
@RequestMapping("/api/v1/courier")
@Tag(name = "Курьеры")
class CourierController(private val rabbit: RabbitSender) {

    @PostMapping("/results")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun publish(@Valid @RequestBody request: CourierResultRequest) {
        try {
            rabbit.send(Rabbit.COURIER, Rabbit.RESULT_KEY, UUID.randomUUID().toString(), request)
        } catch (_: AmqpException) {
            throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "RabbitMQ не отвечает, ответ курьера не отправлен")
        }
    }
}
