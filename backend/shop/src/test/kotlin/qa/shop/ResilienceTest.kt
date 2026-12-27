package qa.shop

import com.networknt.schema.InputFormat
import com.networknt.schema.SchemaRegistry
import com.networknt.schema.SpecificationVersion
import com.sun.net.httpserver.HttpServer
import org.apache.kafka.clients.producer.Producer
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.common.errors.TimeoutException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.awaitility.Awaitility.await
import org.awaitility.core.ConditionTimeoutException
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.kafka.core.DefaultKafkaProducerFactory
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import qa.lab.core.EvidenceType
import qa.lab.core.FlagName
import qa.lab.core.ResilienceFaults
import qa.shop.lab.StandReset
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.system.measureTimeMillis

/** Осторожно, спойлеры: эталонные проверки нагрузки, отказов и контрактов на стороне магазина. */
class ResilienceTest : ShopTestBase() {

    @Autowired lateinit var producers: DefaultKafkaProducerFactory<*, *>
    @Autowired lateinit var stand: StandReset

    private val json = jacksonObjectMapper()

    @BeforeEach
    fun healthyWorld() {
        interceptKafka()
        newWorld()
    }

    private fun newWorld(faults: Set<String> = emptySet()) {
        lab.setActiveFaults(emptySet())
        kafkaIsDown = false
        deliveryStatus = 200
        deliveryDelay = Duration.ZERO
        sentEvents.clear()
        stand.reset()
        lab.drainEvidence()
        lab.setActiveFaults(faults)
    }

    private val probes: Map<String, () -> Unit> = mapOf(
        ResilienceFaults.PRODUCT_QUEUE to {
            repeat(20) { api.get("/api/v1/products/3").ok() }
            val times = inParallel(20) { api -> List(4) { measureTimeMillis { api.get("/api/v1/products/3").ok() } } }.flatten().sorted()
            assertThat(times[(times.size * 95 / 100) - 1]).isLessThan(300)
        },
        ResilienceFaults.SLOWS_DOWN to {
            repeat(5) { api.get("/api/v1/products").ok() }
            val before = medianTime { api.get("/api/v1/products").ok() }
            inParallel(10) { api -> repeat(30) { api.get("/api/v1/products").ok() } }
            assertThat(medianTime { api.get("/api/v1/products").ok() } - before).isLessThan(150)
        },
        ResilienceFaults.MIXED_USERS to {
            val users = listOf("buyer@qa.local", "anna@qa.local").map { it to api.loggedIn(it) }
            val mismatches = inParallel(10) { _, i ->
                val (email, client) = users[i % 2]
                List(5) { client.get("/api/v1/users/me").ok().body["email"].stringValue() }.count { it != email }
            }
            assertThat(mismatches.sum()).isZero()
        },
        ResilienceFaults.NO_FALLBACK to {
            deliveryStatus = 503
            val body = buyer().get(TRACKING).ok(200).body
            assertThat(body["status"].stringValue()).isEqualTo("SHIPPED")
            assertThat(body["delivery"].isNull).isTrue()
            assertThat(body["deliveryAvailable"].booleanValue()).isFalse()
        },
        ResilienceFaults.NO_TIMEOUT to {
            deliveryDelay = Duration.ofSeconds(3)
            val buyer = buyer()
            assertThat(measureTimeMillis { buyer.get(TRACKING) }).isLessThan(2000)
        },
        ResilienceFaults.CONNECTION_HELD to {
            deliveryDelay = Duration.ofSeconds(3)
            val buyer = buyer()
            repeat(5) { api.get("/api/v1/products").ok() }
            Executors.newVirtualThreadPerTaskExecutor().use { pool ->
                repeat(40) { pool.submit { buyer.get(TRACKING) } }
                Thread.sleep(300)
                assertThat(List(3) { measureTimeMillis { api.get("/api/v1/products").ok() } }.max()).isLessThan(500)
            }
        },
        ResilienceFaults.EVENT_LOST to {
            kafkaIsDown = true
            val id = newOrder()
            Thread.sleep(500)
            kafkaIsDown = false
            await().atMost(Duration.ofSeconds(4)).untilAsserted { assertThat(sentEvents).containsKey("$id") }
        },
        ResilienceFaults.EVENT_TIME to {
            val id = newOrder()
            await().atMost(Duration.ofSeconds(4)).until { sentEvents.containsKey("$id") }
            assertThat(EVENT_SCHEMA.validate(sentEvents.getValue("$id"), InputFormat.JSON)).isEmpty()
        },
        ResilienceFaults.STATUS_ENUM to {
            val schema = api.get("/v3/api-docs").ok().body["components"]["schemas"]["DeliveryInfo"]["properties"]["status"]
            val documented = schema["enum"].values().map { it.stringValue() }
            assertThat(documented).hasSize(5)
            assertThat(documented).contains(buyer().get(TRACKING).ok().body["delivery"]["status"].stringValue())
        },
    )

    @Test
    fun `у каждого дефекта магазина есть эталонная проверка`() {
        assertThat(probes.keys).isEqualTo(ResilienceFaults.SHOP)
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
            assertThatThrownBy { probes.getValue(active)() }.isInstanceOfAny(
                AssertionError::class.java, ConditionTimeoutException::class.java, IllegalStateException::class.java,
            )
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
    fun `отслеживание видят владелец и сотрудники, а свежий заказ ещё без доставки`() {
        val body = buyer().get(TRACKING).ok().body
        assertThat(body["delivery"]["status"].stringValue()).isEqualTo("IN_TRANSIT")
        assertThat(body["deliveryAvailable"].booleanValue()).isTrue()
        api.loggedIn("support@qa.local").get(TRACKING).ok()
        assertThat(api.loggedIn("anna@qa.local").get(TRACKING).code).isEqualTo("ORDER_NOT_FOUND")
        assertThat(api.get(TRACKING).status).isEqualTo(401)

        deliveryStatus = 404
        val fresh = buyer().get(TRACKING).ok().body
        assertThat(fresh["delivery"].isNull).isTrue()
        assertThat(fresh["deliveryAvailable"].booleanValue()).isTrue()
    }

    @Test
    fun `магазин ведёт себя так, как записано в контракте с доставкой`() {
        val pact = json.readTree(File("../../contracts/shop-delivery.pact.json"))
        val (found, missing) = pact["interactions"].values().toList()
        deliveryBody = json.writeValueAsString(found["response"]["body"])
        try {
            assertThat(buyer().get(TRACKING).ok().body["delivery"]["updatedAt"].stringValue()).startsWith("2026-01-01T10:00")
        } finally {
            deliveryBody = IN_TRANSIT
        }
        assertThat(missing["response"]["status"].intValue()).isEqualTo(404)
    }

    @Test
    fun `дефекты оставляют следы и показывают флаг`() {
        lab.setActiveFaults(setOf(ResilienceFaults.MIXED_USERS, ResilienceFaults.EVENT_LOST, ResilienceFaults.NO_FALLBACK))
        repeat(3) { buyer().get("/api/v1/users/me").ok() }
        assertThat(lab.drainEvidence()).isEmpty()

        kafkaIsDown = true
        newOrder()
        await().atMost(Duration.ofSeconds(4)).untilAsserted { assertThat(lab.drainEvidence()).contains(EvidenceType.EVENT_LOST) }

        deliveryStatus = 503
        lab.setFlags(mapOf(FlagName.BROKEN_BRIDGE to "QA{bridge}"))
        val response = buyer().get(TRACKING)
        assertThat(response.status).isEqualTo(500)
        assertThat(response.text).contains("QA{bridge}")
    }

    // --- помощники ---

    private fun buyer() = api.loggedIn("buyer@qa.local")

    private fun newOrder(): Long {
        val me = api.newCustomer()
        me.addToCart(3).ok()
        return me.placeOrder().ok(201).body["id"].longValue()
    }

    private fun medianTime(action: () -> Unit): Long = List(7) { measureTimeMillis(action) }.sorted()[3]

    private fun <T> inParallel(threads: Int, action: (Api) -> T): List<T> = inParallel(threads) { api, _ -> action(api) }

    private fun <T> inParallel(threads: Int, action: (Api, Int) -> T): List<T> =
        Executors.newVirtualThreadPerTaskExecutor().use { pool ->
            pool.invokeAll(List(threads) { i -> Callable { action(api, i) } }).map { it.get() }
        }

    /** Обрыв связи с Kafka без настоящего обрыва: он проверяется на живом стенде в e2e. */
    private fun interceptKafka() {
        if (intercepted) return
        intercepted = true
        producers.addPostProcessor { interruptible(it) }
        producers.reset()
    }

    companion object {
        private const val TRACKING = "/api/v1/orders/3/tracking"
        private const val IN_TRANSIT = """{"orderId":3,"status":"IN_TRANSIT","address":"Москва","updatedAt":"2026-01-01T10:00:00Z"}"""

        private val EVENT_SCHEMA = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
            .getSchema(File("../../contracts/order-event.v1.schema.json").readText(), InputFormat.JSON)

        private var intercepted = false
        @Volatile private var kafkaIsDown = false
        @Volatile private var deliveryStatus = 200
        @Volatile private var deliveryDelay = Duration.ZERO
        @Volatile private var deliveryBody = IN_TRANSIT
        private val sentEvents = ConcurrentHashMap<String, String>()

        @Suppress("UNCHECKED_CAST")
        private fun <K, V> interruptible(real: Producer<K, V>): Producer<K, V> =
            Proxy.newProxyInstance(Producer::class.java.classLoader, arrayOf(Producer::class.java)) { _, method, args ->
                if (method.name == "send") {
                    if (kafkaIsDown) throw TimeoutException("Нет связи с брокером")
                    val record = args[0] as ProducerRecord<*, *>
                    sentEvents["${record.key()}"] = "${record.value()}"
                }
                try {
                    method.invoke(real, *(args ?: emptyArray()))
                } catch (e: InvocationTargetException) {
                    throw e.targetException
                }
            } as Producer<K, V>

        /** Вместо доставки — заглушка, которой можно приказать молчать или отказывать. */
        private val delivery: HttpServer = HttpServer.create(InetSocketAddress("localhost", 0), 0).apply {
            executor = Executors.newVirtualThreadPerTaskExecutor()
            createContext("/") { exchange ->
                exchange.use {
                    Thread.sleep(deliveryDelay)
                    val body = if (deliveryStatus == 200) deliveryBody.toByteArray() else ByteArray(0)
                    it.responseHeaders.add("Content-Type", "application/json")
                    it.sendResponseHeaders(deliveryStatus, if (body.isEmpty()) -1 else body.size.toLong())
                    it.responseBody.write(body)
                }
            }
            start()
        }

        @JvmStatic
        @DynamicPropertySource
        fun deliveryUrl(registry: DynamicPropertyRegistry) {
            registry.add("shop.delivery.url") { "http://localhost:${delivery.address.port}" }
        }
    }
}
