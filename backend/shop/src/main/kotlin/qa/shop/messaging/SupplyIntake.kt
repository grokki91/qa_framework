package qa.shop.messaging

import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.clients.producer.ProducerRecord
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import qa.lab.core.Correlation
import qa.lab.core.EvidenceType
import qa.lab.core.LabBus
import qa.lab.core.MessageHeaders
import qa.lab.core.MessagingFaults
import qa.lab.core.Topics
import qa.lab.core.WorldGuard
import qa.lab.core.correlationId
import qa.lab.core.one
import qa.lab.core.withCorrelation
import qa.shop.config.recordAfterCommit
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.concurrent.TimeUnit

/** Приёмка товара: поставщик присылает сообщение в `suppliers.deliveries`, остаток растёт. */
@Component
class SupplyIntake(
    private val jdbc: JdbcClient,
    private val kafka: KafkaTemplate<String, String>,
    private val mapper: ObjectMapper,
    private val lab: LabBus,
    private val guard: WorldGuard,
) {
    private data class Supply(val supplyId: String?, val sku: String?, val quantity: Int?)

    private class Rejected(val code: String, message: String) : Exception(message)

    private val log = LoggerFactory.getLogger(javaClass)

    /** Сколько раз подряд не прочиталось одно и то же сообщение. */
    private var failures = 0

    @KafkaListener(topics = [Topics.SUPPLIES], groupId = "shop-supplies")
    @Transactional
    fun receive(record: ConsumerRecord<String, String?>) {
        Correlation.with(record.correlationId()) { handle(record) }
    }

    private fun handle(record: ConsumerRecord<String, String?>) {
        if (!guard.enter(record.timestamp())) return
        log.info("Kafka: получена поставка из {} offset={}", record.topic(), record.offset())
        try {
            val supply = parse(record.value())
            failures = 0
            accept(supply)
        } catch (e: Rejected) {
            failures = 0
            val lost = e.code != MALFORMED && lab.isFaultOn(MessagingFaults.SUPPLY_ERROR_LOST)
            if (!lost) sendToDeadLetters(record, e)
        }
    }

    private fun parse(value: String?): Supply {
        val json = try {
            mapper.readTree(value.orEmpty())
        } catch (e: JacksonException) {
            if (lab.isFaultOn(MessagingFaults.SUPPLY_POISON)) {
                // Дефект: нечитаемое сообщение повторяется бесконечно, а следующие ждут за ним
                if (++failures == BLOCKED_AFTER) lab.recordEvidence(EvidenceType.INTAKE_BLOCKED)
                throw IllegalStateException("Не удалось прочитать поставку", e)
            }
            throw Rejected(MALFORMED, "Сообщение не читается как JSON")
        }
        if (!json.isObject) throw Rejected(MALFORMED, "Ожидается объект JSON")
        requireKnownFields(json)

        val supply = try {
            mapper.treeToValue(json, Supply::class.java)
        } catch (_: JacksonException) {
            throw Rejected(MALFORMED, "Неверный тип поля")
        }
        if (supply.supplyId.isNullOrBlank() || supply.sku.isNullOrBlank() || supply.quantity == null) {
            throw Rejected(MALFORMED, "Нужны поля supplyId, sku и quantity")
        }
        return supply
    }

    /** Дефект: новая версия поставщика с лишним полем ломает приёмку. */
    private fun requireKnownFields(json: JsonNode) {
        if (!lab.isFaultOn(MessagingFaults.SUPPLY_STRICT_SCHEMA)) return
        val unknown = json.propertyNames() - setOf("supplyId", "sku", "quantity")
        if (unknown.isNotEmpty()) throw Rejected(MALFORMED, "Неизвестные поля: ${unknown.joinToString()}")
    }

    private fun accept(supply: Supply) {
        val quantity = supply.quantity!!
        if (quantity !in 1..MAX_QUANTITY) throw Rejected("INVALID_QUANTITY", "Количество — от 1 до $MAX_QUANTITY")
        val known = jdbc.sql("SELECT count(*) FROM products WHERE sku = :sku AND active").param("sku", supply.sku).one<Long>() > 0
        if (!known) throw Rejected("UNKNOWN_SKU", "Нет товара с артикулом ${supply.sku}")

        val first = jdbc.sql("INSERT INTO supplies (supply_id, sku, quantity) VALUES (:id, :sku, :quantity) ON CONFLICT DO NOTHING")
            .param("id", supply.supplyId).param("sku", supply.sku).param("quantity", quantity).update() == 1
        if (!first) {
            if (!lab.isFaultOn(MessagingFaults.SUPPLY_DUPLICATE)) return
            lab.recordAfterCommit(EvidenceType.SUPPLY_APPLIED_TWICE)
        }
        jdbc.sql("UPDATE products SET stock = stock + :quantity WHERE sku = :sku")
            .param("quantity", quantity).param("sku", supply.sku).update()
    }

    private fun sendToDeadLetters(record: ConsumerRecord<String, String?>, reason: Rejected) {
        val copy = ProducerRecord<String, String>(Topics.SUPPLIES_DLT, record.key(), record.value())
        copy.headers()
            .add(MessageHeaders.ERROR_CODE, reason.code.toByteArray())
            .add(MessageHeaders.ERROR_MESSAGE, reason.message.orEmpty().toByteArray())
        kafka.send(copy.withCorrelation()).get(10, TimeUnit.SECONDS)
        log.info("Kafka: поставка отправлена в {} причина={}", Topics.SUPPLIES_DLT, reason.code)
    }

    private companion object {
        const val MALFORMED = "MALFORMED_MESSAGE"
        const val MAX_QUANTITY = 1000
        const val BLOCKED_AFTER = 3
    }
}
