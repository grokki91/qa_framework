package qa.lab.core

import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.clients.producer.ProducerRecord
import org.slf4j.MDC
import java.util.UUID

/**
 * Сквозной номер действия. Его придумывает клиент, а сервисы передают дальше: из HTTP в outbox, оттуда в заголовки
 * Kafka и RabbitMQ. Каждая строка лога содержит этот номер, поэтому один поиск показывает весь путь.
 */
object Correlation {
    const val HTTP_HEADER = "X-Correlation-Id"
    const val MDC_KEY = "correlationId"

    /** Номер приходит снаружи и попадает в лог: перевод строки или километровый текст там не нужны. */
    private val ALLOWED = Regex("[A-Za-z0-9._-]{1,64}")

    fun current(): String? = MDC.get(MDC_KEY)

    fun acceptedOrNew(id: String?): String = id?.takeIf(ALLOWED::matches) ?: UUID.randomUUID().toString()

    /** Выполняет [block] под номером [id]. Если номера нет или он негодный, придумывает новый. */
    inline fun <T> with(id: String?, block: () -> T): T {
        val previous = current()
        MDC.put(MDC_KEY, acceptedOrNew(id))
        try {
            return block()
        } finally {
            if (previous == null) MDC.remove(MDC_KEY) else MDC.put(MDC_KEY, previous)
        }
    }
}

fun ConsumerRecord<*, *>.correlationId(): String? = headers().lastHeader(MessageHeaders.CORRELATION_ID)?.value()?.decodeToString()

fun <K, V> ProducerRecord<K, V>.withCorrelation(id: String? = Correlation.current()): ProducerRecord<K, V> = apply {
    if (id != null) headers().add(MessageHeaders.CORRELATION_ID, id.toByteArray())
}
