package qa.shop

import com.sun.net.httpserver.HttpServer
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.awaitility.Awaitility.await
import org.awaitility.core.ConditionTimeoutException
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.TestPropertySource
import qa.lab.core.EvidenceType
import qa.lab.core.FlagName
import qa.lab.core.ObservabilityFaults
import qa.lab.core.StandConditions
import qa.lab.core.Topics
import qa.shop.lab.StandReset
import java.net.InetSocketAddress
import java.time.Duration
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Запоминает заголовки событий, как их видит служба доставки. */
class SentOrders {
    val headers = ConcurrentHashMap<String, Map<String, String>>()

    @KafkaListener(topics = [Topics.ORDERS], groupId = "observability-test", properties = ["auto.offset.reset=earliest"])
    fun receive(record: ConsumerRecord<String, String>) {
        headers[record.key()] = record.headers().associate { it.key() to it.value().decodeToString() }
    }
}

@TestConfiguration(proxyBeanMethods = false)
class SentOrdersConfig {
    @Bean
    fun sentOrders() = SentOrders()
}

/** Осторожно, спойлеры: эталонные проверки логов, метрик и трассировки на стороне магазина. */
@Import(SentOrdersConfig::class)
@TestPropertySource(properties = ["logging.file.name=build/observability-test.log", "management.tracing.export.enabled=true"])
class ObservabilityTest : ShopTestBase() {

    @Autowired lateinit var stand: StandReset
    @Autowired lateinit var sent: SentOrders

    private fun newWorld(faults: Set<String> = emptySet()) {
        cleanWorld()
        lab.setConditions(emptySet())
        stand.reset()
        sent.headers.clear()
        lab.setActiveFaults(faults)
    }

    private val probes: Map<String, () -> Unit> = mapOf(
        ObservabilityFaults.ORDER_COUNTED_TWICE to {
            val me = customerWithCart()
            repeat(2) { me.placeOrder(key = "same-key").ok(200, 201) }
            assertThat(metric("shop_orders_total")).isEqualTo(1.0)
        },
        ObservabilityFaults.DECLINE_COUNTED_AS_PAID to {
            val me = customerWithCart()
            assertThat(me.pay(me.order(), DECLINED_CARD).status).isEqualTo(402)
            assertThat(metric("shop_payments_total", "result=\"declined\"")).isEqualTo(1.0)
            assertThat(metric("shop_payments_total", "result=\"paid\"")).isZero()
        },
        ObservabilityFaults.LABEL_PER_CUSTOMER to {
            repeat(3) { customerWithCart().order() }
            assertThat(series("shop_orders_total")).hasSize(1)
        },
        ObservabilityFaults.OUTBOX_GAUGE_STUCK to {
            lab.setConditions(setOf(StandConditions.SLOW_EVENTS))
            customerWithCart().order()
            assertThat(metric("shop_outbox_pending")).isEqualTo(1.0)
        },
        ObservabilityFaults.CORRELATION_LOST to {
            val me = customerWithCart()
            val id = me.post("/api/v1/orders", mapOf("address" to "Москва"), mapOf("X-Correlation-Id" to "obs-1")).ok(201).body["id"].longValue()
            assertThat(headersOf(id)["x-correlation-id"]).isEqualTo("obs-1")
        },
        ObservabilityFaults.CARD_IN_LOG to {
            val me = customerWithCart()
            me.pay(me.order(), "4000123412341234")
            assertThat(log()).contains("Банк отклонил оплату").doesNotContain("4000123412341234")
        },
        ObservabilityFaults.SILENT_FAILURE to {
            val action = "silent-${UUID.randomUUID()}"
            api.loggedIn("buyer@qa.local").send("GET", "/api/v1/orders/3/tracking", headers = mapOf("X-Correlation-Id" to action)).ok()
            assertThat(log().lines().filter { action in it && "WARN" in it && "order=3" in it }).hasSize(1)
        },
        ObservabilityFaults.TRACE_TORN to {
            val trace = UUID.randomUUID().toString().replace("-", "")
            val me = customerWithCart()
            val id = me.post("/api/v1/orders", mapOf("address" to "Москва"), mapOf("traceparent" to "00-$trace-00f067aa0ba902b7-01")).ok(201).body["id"].longValue()
            assertThat(headersOf(id)["traceparent"]).startsWith("00-$trace-")
        },
    )

    @Test
    fun `у каждого дефекта магазина есть эталонная проверка`() {
        assertThat(probes.keys).isEqualTo(ObservabilityFaults.SHOP)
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
            for ((name, probe) in probes) {
                newWorld(setOf(active))
                if (name == active) {
                    assertThatThrownBy { probe() }.isInstanceOfAny(AssertionError::class.java, ConditionTimeoutException::class.java)
                } else try {
                    probe()
                } catch (e: Throwable) {
                    throw AssertionError("Дефект $active сломал чужую проверку $name", e)
                }
            }
        }
    }

    @Test
    fun `доставка получает ту же трассировку по HTTP`() {
        newWorld()
        val trace = UUID.randomUUID().toString().replace("-", "")
        api.loggedIn("buyer@qa.local")
            .send("GET", "/api/v1/orders/3/tracking", headers = mapOf("traceparent" to "00-$trace-00f067aa0ba902b7-01")).ok()
        assertThat(seenByDelivery).startsWith("00-$trace-")
    }

    @Test
    fun `события могут задержаться, но не пропадают`() {
        newWorld()
        lab.setConditions(setOf(StandConditions.SLOW_EVENTS))
        val id = customerWithCart().order()
        Thread.sleep(1500)
        assertThat(sent.headers).doesNotContainKey("$id")
        await().atMost(Duration.ofSeconds(8)).until { sent.headers.containsKey("$id") }
        await().atMost(Duration.ofSeconds(2)).untilAsserted { assertThat(metric("shop_outbox_pending")).isZero() }
    }

    @Test
    fun `дефекты оставляют следы, а переключение без сброса не ломает метрики`() {
        newWorld(setOf(ObservabilityFaults.OUTBOX_GAUGE_STUCK, ObservabilityFaults.CARD_IN_LOG, ObservabilityFaults.LABEL_PER_CUSTOMER))
        lab.setFlags(mapOf(FlagName.CHATTY_LOG to "QA{chatty}"))
        lab.setConditions(setOf(StandConditions.SLOW_EVENTS))
        val me = customerWithCart()
        val id = me.order()
        metric("shop_outbox_pending")
        assertThat(lab.drainEvidence()).isEmpty()
        Thread.sleep(3200)
        assertThat(metric("shop_outbox_pending")).isZero()
        assertThat(lab.drainEvidence()).containsExactly(EvidenceType.BLIND_ALERT)
        me.pay(id, DECLINED_CARD)
        assertThat(log()).contains("QA{chatty}")

        assertThat(series("shop_orders_total").single()).contains("customer=")
        lab.setActiveFaults(emptySet())
        customerWithCart().order()
        assertThat(series("shop_orders_total").single()).doesNotContain("customer=")
    }

    // --- помощники ---

    private fun customerWithCart(): Api = api.newCustomer().also { it.addToCart(3).ok() }

    private fun Api.order(): Long = placeOrder().ok(201).body["id"].longValue()

    private fun Api.pay(id: Long, card: String) = post("/api/v1/orders/$id/payment", mapOf("cardNumber" to card))

    private fun series(name: String) = api.get("/actuator/prometheus").ok().text.lines().filter { it.startsWith("$name ") || it.startsWith("$name{") }

    private fun metric(name: String, label: String = ""): Double = series(name).filter { label in it }.sumOf { it.substringAfterLast(' ').toDouble() }

    private fun log(): String = api.get("/actuator/logfile").ok().text

    private fun headersOf(orderId: Long): Map<String, String> {
        await().atMost(Duration.ofSeconds(8)).until { sent.headers.containsKey("$orderId") }
        return sent.headers.getValue("$orderId")
    }

    companion object {
        private const val DECLINED_CARD = "4000000000000002"
        @Volatile private var seenByDelivery: String? = null

        /** Доставка, которая всегда отвечает ошибкой. */
        private val delivery: HttpServer = HttpServer.create(InetSocketAddress("localhost", 0), 0).apply {
            createContext("/") {
                seenByDelivery = it.requestHeaders.getFirst("traceparent")
                it.sendResponseHeaders(503, -1)
                it.close()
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
