package qa.shop

import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.serialization.StringDeserializer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.awaitility.Awaitility.await
import org.awaitility.core.ConditionTimeoutException
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.kafka.autoconfigure.KafkaConnectionDetails
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.kafka.core.KafkaTemplate
import qa.lab.core.EvidenceType
import qa.lab.core.FlagName
import qa.lab.core.MessagingFaults
import qa.lab.core.Topics
import qa.shop.lab.StandReset
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.time.Duration
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Осторожно, спойлеры: эталонные проверки обмена сообщениями на стороне магазина. */
class MessagingTest : ShopTestBase() {

    @Autowired lateinit var kafka: KafkaTemplate<String, String>
    @Autowired lateinit var connection: KafkaConnectionDetails
    @Autowired lateinit var stand: StandReset

    private val json = jacksonObjectMapper()

    @BeforeEach
    fun cleanBrokers() = newWorld()

    private fun newWorld(faults: Set<String> = emptySet()) {
        lab.setActiveFaults(emptySet())
        stand.reset()
        lab.startNewWorld()
        lab.setActiveFaults(faults)
    }

    private val probes: Map<String, () -> Unit> = mapOf(
        MessagingFaults.EVENT_KEY to {
            val (me, id) = newOrder()
            me.pay(id).ok()
            val events = orderEvents(id, 2)
            assertThat(events.map { it.key() }).containsOnly("$id")
            assertThat(events.map { it.partition() }.toSet()).hasSize(1)
        },
        MessagingFaults.EVENT_TOTAL to {
            val (_, id) = newOrder()
            assertThat(json.readTree(orderEvents(id, 1).single().value())["order"]["total"].decimalValue()).isEqualByComparingTo("2289.00")
        },
        MessagingFaults.PHANTOM_PAID to {
            val (me, id) = newOrder()
            assertThat(me.pay(id, "4000000000000002").status).isEqualTo(402)
            me.post("/api/v1/orders/$id/cancel").ok()
            assertThat(orderEvents(id, 2).map { it.type() }).containsExactly("order.created", "order.cancelled")
        },
        MessagingFaults.SUPPLY_DUPLICATE to {
            val id = UUID.randomUUID().toString()
            supply("""{"supplyId":"$id","sku":"EL-1003","quantity":10}""")
            supply("""{"supplyId":"$id","sku":"EL-1003","quantity":10}""")
            supplyMarker()
            assertThat(stock(3)).isEqualTo(70)
        },
        MessagingFaults.SUPPLY_POISON to {
            supply("{broken")
            supplyMarker()
            assertThat(deadLetters(1).single().errorCode()).isEqualTo("MALFORMED_MESSAGE")
        },
        MessagingFaults.SUPPLY_ERROR_LOST to {
            supply("""{"supplyId":"a","sku":"NOPE","quantity":10}""")
            supply("""{"supplyId":"b","sku":"EL-1003","quantity":-10}""")
            supplyMarker()
            assertThat(deadLetters(2).map { it.errorCode() }).containsExactly("UNKNOWN_SKU", "INVALID_QUANTITY")
        },
        MessagingFaults.SUPPLY_STRICT_SCHEMA to {
            supply("""{"supplyId":"c","sku":"EL-1003","quantity":10,"truck":"А123АА"}""")
            await().atMost(WAIT).untilAsserted { assertThat(stock(3)).isEqualTo(70) }
        },
    )

    @Test
    fun `у каждого дефекта магазина есть эталонная проверка`() {
        assertThat(probes.keys).isEqualTo(MessagingFaults.SHOP)
    }

    @TestFactory
    fun `исправная версия проходит все проверки`() = probes.map { (fault, probe) ->
        DynamicTest.dynamicTest(fault) {
            newWorld()
            probe()
        }
    }

    @TestFactory
    fun `каждый дефект ловится своей проверкой и только ею`() = probes.keys.map { active ->
        DynamicTest.dynamicTest(active) {
            newWorld(setOf(active))
            assertThatThrownBy { probes.getValue(active)() }
                .isInstanceOfAny(AssertionError::class.java, ConditionTimeoutException::class.java)
            for ((other, probe) in probes) {
                if (other == active) continue
                newWorld(setOf(active))
                try {
                    probe()
                } catch (e: Throwable) {
                    throw AssertionError("Дефект $active сломал чужую проверку $other", e)
                }
            }
        }
    }

    @Test
    fun `события заказа идут по порядку, без пропусков и без комментария`() {
        val (me, id) = newOrder()
        me.pay(id).ok()
        val support = api.loggedIn("support@qa.local")
        support.patch("/api/v1/orders/$id/status", mapOf("status" to "ASSEMBLING")).ok()
        support.patch("/api/v1/orders/$id/status", mapOf("status" to "SHIPPED")).ok()
        kafka.send(Topics.DELIVERY_EVENTS, "$id", """{"eventType":"delivery.completed","orderId":$id}""")

        val events = orderEvents(id, 5)
        assertThat(events.map { it.type() })
            .containsExactly("order.created", "order.paid", "order.assembling", "order.shipped", "order.delivered")
        val bodies = events.map { json.readTree(it.value()) }
        assertThat(bodies.map { it["sequence"].intValue() }).containsExactly(1, 2, 3, 4, 5)
        assertThat(bodies.map { it["eventId"].stringValue() }).doesNotHaveDuplicates()
        assertThat(events.joinToString { it.value() }).doesNotContain("Секрет")
        assertThat(me.get("/api/v1/orders/$id").body["status"].stringValue()).isEqualTo("DELIVERED")
    }

    @Test
    fun `доставка засчитывается только отправленному заказу`() {
        val (me, id) = newOrder()
        fun complete() = kafka.send(Topics.DELIVERY_EVENTS, """{"eventType":"delivery.completed","orderId":$id}""").get()
        complete()
        kafka.send(Topics.DELIVERY_EVENTS, "{broken").get()
        Thread.sleep(500)
        assertThat(me.get("/api/v1/orders/$id").body["status"].stringValue()).isEqualTo("NEW")

        lab.setActiveFaults(setOf(MessagingFaults.COURIER_TRUSTED))
        complete()
        await().atMost(WAIT).untilAsserted {
            assertThat(me.get("/api/v1/orders/$id").body["status"].stringValue()).isEqualTo("DELIVERED")
        }
        assertThat(lab.drainEvidence()).containsExactly(EvidenceType.DELIVERED_WITHOUT_SHIPPING)
    }

    @Test
    fun `дефекты приёмки оставляют следы, а лишнее событие несёт флаг`() {
        lab.setActiveFaults(setOf(MessagingFaults.SUPPLY_DUPLICATE, MessagingFaults.SUPPLY_POISON, MessagingFaults.PHANTOM_PAID))
        lab.setFlags(mapOf(FlagName.PHANTOM_PAID to "QA{phantom}"))
        repeat(2) { supply("""{"supplyId":"x","sku":"EL-1003","quantity":1}""") }
        supply("{broken")
        val evidence = mutableListOf<String>()
        await().atMost(WAIT).until { evidence += lab.drainEvidence(); evidence.size == 2 }
        assertThat(evidence).containsExactly(EvidenceType.SUPPLY_APPLIED_TWICE, EvidenceType.INTAKE_BLOCKED)

        val (me, id) = newOrder()
        me.pay(id, "4000000000000002")
        val phantom = orderEvents(id, 2).last()
        assertThat(phantom.type()).isEqualTo("order.paid")
        assertThat(phantom.header("debug-trace")).isEqualTo("QA{phantom}")
    }

    @Test
    fun `сообщения прошлого занятия не попадают в новое`() {
        supply("""{"supplyId":"old","sku":"EL-1003","quantity":10}""")
        await().atMost(WAIT).until { stock(3) == 70 }
        val (_, id) = newOrder()
        orderEvents(id, 1)
        newWorld()
        assertThat(stock(3)).isEqualTo(60)
        assertThat(read(Topics.ORDERS) + read(Topics.SUPPLIES)).isEmpty()
    }

    // --- помощники ---

    private fun newOrder(): Pair<Api, Long> {
        val me = api.newCustomer()
        me.addToCart(3).ok()
        val order = me.post("/api/v1/orders", mapOf("address" to "Москва", "comment" to "Секрет")).ok(201)
        return me to order.body["id"].longValue()
    }

    private fun Api.pay(id: Long, card: String = "4242424242424242") = post("/api/v1/orders/$id/payment", mapOf("cardNumber" to card))

    private fun supply(body: String) {
        kafka.send(Topics.SUPPLIES, body).get(5, TimeUnit.SECONDS)
    }

    /** Поставка другого товара в конце очереди: когда она применилась, обработано и всё до неё. */
    private fun supplyMarker() {
        supply("""{"supplyId":"${UUID.randomUUID()}","sku":"BK-2004","quantity":1}""")
        await().atMost(WAIT).untilAsserted { assertThat(stock(11)).isEqualTo(121) }
    }

    private fun stock(id: Long) = api.get("/api/v1/products/$id").ok().body["stock"].intValue()

    private fun orderEvents(orderId: Long, count: Int) = readUntil(Topics.ORDERS, count) { value(it)["order"]["id"].longValue() == orderId }
        .sortedBy { value(it)["sequence"].intValue() }

    private fun deadLetters(count: Int) = readUntil(Topics.SUPPLIES_DLT, count) { true }

    private fun value(record: ConsumerRecord<String, String>): JsonNode = json.readTree(record.value())

    @Test
    @ExtendWith(OutputCaptureExtension::class)
    fun `номер действия доходит до Kafka, а в логах есть путь и нет секретов`(output: CapturedOutput) {
        val session = api.login("buyer@qa.local").ok().body
        val me = api.withToken(session["accessToken"].stringValue())
        me.addToCart(3).ok()
        val action = "act-${UUID.randomUUID()}"
        val id = me.post("/api/v1/orders", mapOf("address" to "Москва"), mapOf("X-Correlation-Id" to action)).ok(201).body["id"].longValue()
        me.pay(id).ok()

        val events = orderEvents(id, 2)
        assertThat(events[0].header("x-correlation-id")).isEqualTo(action)
        assertThat(events[1].header("x-correlation-id")).isNotBlank().isNotEqualTo(action)
        assertThat(json.readTree(events[0].value()).propertyNames()).doesNotContain("correlationId")

        await().atMost(WAIT).untilAsserted {
            assertThat(output.out.lines().filter { action in it }.joinToString("\n"))
                .contains("Заказ создан order=$id", "HTTP POST /api/v1/orders -> 201", "Kafka: отправлено order.created")
        }
        assertThat(output.out).contains("Статус заказа изменён order=$id NEW -> PAID").doesNotContain(
            "Password1", "4242424242424242", session["accessToken"].stringValue(), session["refreshToken"].stringValue(),
        )
    }

    @Test
    @ExtendWith(OutputCaptureExtension::class)
    fun `номер из события доставки продолжается в событии магазина`(output: CapturedOutput) {
        val event = ProducerRecord(Topics.DELIVERY_EVENTS, "3", """{"eventId":"${UUID.randomUUID()}","eventType":"delivery.completed","orderId":3}""")
        event.headers().add("x-correlation-id", "courier-1".toByteArray())
        kafka.send(event).get(5, TimeUnit.SECONDS)
        assertThat(orderEvents(3, 1).single().header("x-correlation-id")).isEqualTo("courier-1")
        assertThat(output.out.lines().filter { "courier-1" in it }.joinToString("\n"))
            .contains("Kafka: получено delivery.completed", "Статус заказа изменён order=3 SHIPPED -> DELIVERED")
    }

    private fun readUntil(topic: String, count: Int, filter: (ConsumerRecord<String, String>) -> Boolean): List<ConsumerRecord<String, String>> {
        var found = emptyList<ConsumerRecord<String, String>>()
        await().atMost(WAIT).untilAsserted {
            found = read(topic).filter(filter)
            assertThat(found).describedAs("сообщения в $topic").hasSizeGreaterThanOrEqualTo(count)
        }
        return found
    }

    private fun read(topic: String): List<ConsumerRecord<String, String>> {
        val config = mapOf<String, Any>("bootstrap.servers" to connection.bootstrapServers)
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

    private fun ConsumerRecord<String, String>.header(name: String): String? = headers().lastHeader(name)?.value()?.decodeToString()
    private fun ConsumerRecord<String, String>.type() = header("event-type")
    private fun ConsumerRecord<String, String>.errorCode() = header("error-code")

    private companion object {
        val WAIT: Duration = Duration.ofSeconds(4)
    }
}
