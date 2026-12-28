package qa.delivery

import org.slf4j.LoggerFactory
import org.springframework.amqp.AmqpException
import org.springframework.amqp.core.Message
import org.springframework.amqp.core.MessageBuilder
import org.springframework.amqp.core.MessageProperties
import org.springframework.amqp.rabbit.core.RabbitTemplate
import org.springframework.stereotype.Component
import qa.lab.core.Correlation
import qa.lab.core.LabBus
import qa.lab.core.MessageHeaders
import qa.lab.core.ResilienceFaults
import tools.jackson.databind.ObjectMapper

@Component
class RabbitSender(private val rabbit: RabbitTemplate, private val mapper: ObjectMapper, private val lab: LabBus) {

    private val log = LoggerFactory.getLogger(javaClass)

    fun publish(exchange: String, routingKey: String, messageId: String, body: Any) {
        try {
            send(exchange, routingKey, messageId, body)
        } catch (e: AmqpException) {
            // Дефект: ошибка проглочена, событие считается обработанным, и отправку никто не повторит
            if (!lab.isFaultOn(ResilienceFaults.TASK_LOST)) throw e
            log.warn("RabbitMQ недоступен, сообщение {} пропущено", messageId)
        }
    }

    fun send(exchange: String, routingKey: String, messageId: String, body: Any) {
        val message = MessageBuilder.withBody(mapper.writeValueAsBytes(body))
            .setContentType(MessageProperties.CONTENT_TYPE_JSON)
            .setMessageId(messageId)
            .build()
        lab.worldStartedAt()?.let { message.messageProperties.setHeader(MessageHeaders.WORLD, it) }
        message.keepCorrelation()
        rabbit.send(exchange, routingKey, message)
        log.info("RabbitMQ: отправлено в обменник {} ключ={} message={}", exchange, routingKey, messageId)
    }

    /** Кладёт сообщение в очередь недоставленных вместе с причиной. */
    fun deadLetter(queue: String, original: Message, code: String, reason: String) {
        original.messageProperties.setHeader(MessageHeaders.ERROR_CODE, code)
        original.messageProperties.setHeader(MessageHeaders.ERROR_MESSAGE, reason)
        original.keepCorrelation()
        // Пустой обменник доставляет напрямую в очередь с таким именем
        rabbit.send("", queue, original)
        log.info("RabbitMQ: отправлено в очередь недоставленных {} причина={}", queue, code)
    }

    fun forward(exchange: String, original: Message) {
        original.keepCorrelation()
        rabbit.send(exchange, original.messageProperties.receivedRoutingKey.orEmpty(), original)
        log.info("RabbitMQ: отправлено на повтор в обменник {} ключ={}", exchange, original.messageProperties.receivedRoutingKey)
    }

    private fun Message.keepCorrelation() {
        Correlation.current()?.let { messageProperties.setHeader(MessageHeaders.CORRELATION_ID, it) }
    }
}

fun Message.correlationId(): String? = messageProperties.headers[MessageHeaders.CORRELATION_ID]?.toString()

/** Время начала занятия, в котором отправлено сообщение. У сообщений тестировщика его нет. */
fun Message.world(): Long? = (messageProperties.headers[MessageHeaders.WORLD] as? Number)?.toLong()
