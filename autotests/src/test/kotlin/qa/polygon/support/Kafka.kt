package qa.polygon.support

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.clients.producer.KafkaProducer
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.serialization.StringDeserializer
import org.apache.kafka.common.serialization.StringSerializer
import java.time.Duration
import java.util.concurrent.TimeUnit

/** Доступ к Kafka. Адрес можно поменять переменной окружения KAFKA_BOOTSTRAP. */
object Kafka {

    private val bootstrap = System.getenv("KAFKA_BOOTSTRAP") ?: "127.0.0.1:9092"

    private val producer by lazy {
        KafkaProducer(mapOf<String, Any>("bootstrap.servers" to bootstrap), StringSerializer(), StringSerializer())
    }

    /** Отправляет сообщение и ждёт подтверждения брокера. */
    fun send(topic: String, value: String, key: String? = null) {
        producer.send(ProducerRecord(topic, key, value)).get(10, TimeUnit.SECONDS)
    }

    /** Читает все сообщения топика от начала до текущего конца. Группа не нужна: чужие offset не сдвигаются. */
    fun readAll(topic: String): List<ConsumerRecord<String?, String>> {
        val config = mapOf<String, Any>("bootstrap.servers" to bootstrap)
        return KafkaConsumer(config, StringDeserializer(), StringDeserializer()).use { consumer ->
            val partitions = consumer.partitionsFor(topic).map { TopicPartition(topic, it.partition()) }
            consumer.assign(partitions)
            consumer.seekToBeginning(partitions)
            val ends = consumer.endOffsets(partitions)
            buildList {
                while (partitions.any { consumer.position(it) < ends.getValue(it) }) {
                    addAll(consumer.poll(Duration.ofMillis(200)))
                }
            }
        }
    }
}

fun ConsumerRecord<String?, String>.json(): JsonNode = ObjectMapper().readTree(value())

fun ConsumerRecord<String?, String>.header(name: String): String? = headers().lastHeader(name)?.value()?.decodeToString()
