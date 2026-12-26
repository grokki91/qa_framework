package qa.shop

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.awaitility.Awaitility.await
import org.awaitility.core.ConditionTimeoutException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.transaction.support.TransactionTemplate
import qa.lab.core.EvidenceType
import qa.lab.core.FlagName
import qa.lab.core.RealtimeFaults
import qa.lab.core.Topics
import qa.shop.lab.StandReset
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.stream.Stream

/** Осторожно, спойлеры: эталонные проверки SSE, чата и сквозных сценариев. */
class RealtimeTest : ShopTestBase() {

    @Autowired lateinit var stand: StandReset
    @Autowired lateinit var kafka: KafkaTemplate<String, String>

    @Autowired lateinit var transactions: TransactionTemplate
    @Autowired lateinit var jdbc: JdbcClient

    private val json = jacksonObjectMapper()
    private val http = HttpClient.newHttpClient()
    private val opened = CopyOnWriteArrayList<AutoCloseable>()

    @AfterEach
    fun closeConnections() {
        opened.forEach { it.close() }
        opened.clear()
    }

    private fun newWorld(faults: Set<String> = emptySet()) {
        closeConnections()
        lab.setActiveFaults(emptySet())
        lab.startNewWorld()
        stand.reset()
        lab.drainEvidence()
        lab.setActiveFaults(faults)
    }

    private val probes: Map<String, () -> Unit> = mapOf(
        RealtimeFaults.REPLAY_LOST to {
            val (me, id) = newOrder()
            val first = me.events(id).awaitStatuses("NEW").single().id
            me.pay(id)
            advance(id, "ASSEMBLING")
            me.events(id, lastEventId = first).awaitStatuses("PAID", "ASSEMBLING")
        },
        RealtimeFaults.REPLAY_FOREIGN to {
            val events = buyer().events(3, lastEventId = "0")
            await().atMost(WAIT).until { events.received.isNotEmpty() }
            assertThat(events.received.map { it.body["orderId"].longValue() }).containsOnly(3)
        },
        RealtimeFaults.ENDLESS_RECONNECT to {
            assertThat(buyer().events(1, lastEventId = "999").status).isEqualTo(204)
        },
        RealtimeFaults.CHAT_ROLE_TRUSTED to {
            val chat = buyer().chat(3)
            chat.send("type" to "message", "orderId" to 3, "clientId" to "c1", "text" to "Верните деньги", "role" to "SUPPORT")
            assertThat(chat.next("message")["message"]["role"].stringValue()).isEqualTo("CUSTOMER")
        },
        RealtimeFaults.CHAT_DUPLICATE to {
            val chat = buyer().chat(3)
            repeat(2) { chat.say(3, "привет", "c1") }
            assertThat(List(2) { chat.next("message")["message"]["id"].longValue() }.toSet()).hasSize(1)
            assertThat(texts(buyer().chat(3, join = false).join(3))).containsExactly("привет")
        },
        RealtimeFaults.CHAT_LEAK to {
            val mine = buyer().chat(3)
            val anna = api.loggedIn("anna@qa.local").chat(2)
            anna.say(2, "секрет")
            anna.next("message")
            // Своё сообщение — маркер: всё, что разослано раньше, уже пришло
            mine.say(3, "маркер")
            assertThat(mine.next("message")["message"]["text"].stringValue()).isEqualTo("маркер")
        },
        RealtimeFaults.CHAT_ERROR_CLOSES to {
            val chat = buyer().chat(3)
            chat.raw("{broken")
            assertThat(chat.next("error")["code"].stringValue()).isEqualTo("MALFORMED_MESSAGE")
            Thread.sleep(200)
            assertThat(chat.closeCode).isNull()
            chat.say(3, "я ещё здесь")
            chat.next("message")
        },
        RealtimeFaults.COURIER_NOT_STREAMED to {
            val events = buyer().events(3)
            events.awaitStatuses("SHIPPED")
            deliver(3)
            events.awaitStatuses("SHIPPED", "DELIVERED")
        },
        RealtimeFaults.CANCEL_WITHOUT_REFUND to {
            val (me, id) = newOrder()
            me.pay(id)
            me.post("/api/v1/orders/$id/cancel").ok()
            assertThat(refunded(id)).isEqualTo("2289.00")
        },
    )

    @Test
    fun `у каждого дефекта магазина есть эталонная проверка`() {
        assertThat(probes.keys).isEqualTo(RealtimeFaults.SHOP)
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
            assertThatThrownBy { probes.getValue(active)() }.isInstanceOfAny(AssertionError::class.java, ConditionTimeoutException::class.java)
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

    // --- SSE -------------------------------------------------------------------

    @Test
    fun `поток показывает весь путь заказа и закрывается сам`() {
        val (me, id) = newOrder()
        val events = me.events(id)
        assertThat(events.contentType).startsWith("text/event-stream")
        events.awaitStatuses("NEW")
        me.pay(id)
        listOf("ASSEMBLING", "SHIPPED").forEach { advance(id, it) }
        deliver(id)
        val received = events.awaitStatuses("NEW", "PAID", "ASSEMBLING", "SHIPPED", "DELIVERED")
        assertThat(received.map { it.id.toLong() }).isSorted().doesNotHaveDuplicates()
        await().atMost(WAIT).until { events.finished }
        assertThat(me.events(id, lastEventId = received[2].id).awaitStatuses("SHIPPED", "DELIVERED")).hasSize(2)
        assertThat(me.events(id, lastEventId = received.last().id).status).isEqualTo(204)
    }

    @Test
    fun `поток открыт только владельцу`() {
        assertThat(api.events(3).status).isEqualTo(401)
        assertThat(buyer().events(2).status).isEqualTo(404)
        assertThat(support().events(3).status).isEqualTo(404)
        assertThat(buyer().events(3, lastEventId = "abc").status).isEqualTo(400)
    }

    @Test
    fun `флаг лежит в истории Анны и виден только из-за дефекта`() {
        lab.setFlags(mapOf(FlagName.FOREIGN_PAST to "QA{test}"))
        seeder.reset()
        assertThat(buyer().events(3, lastEventId = "0").awaitStatuses("SHIPPED").single().body["note"].isNull).isTrue()
        lab.setActiveFaults(setOf(RealtimeFaults.REPLAY_FOREIGN))
        val leaked = buyer().events(3, lastEventId = "0")
        await().atMost(WAIT).until { leaked.received.any { "QA{test}" in it.body.toString() } }
    }

    // --- чат -------------------------------------------------------------------

    @Test
    fun `покупатель и поддержка видят сообщения друг друга, новый участник — историю`() {
        val me = buyer().chat(3)
        val support = support().chat(3)
        me.say(3, "Где заказ?")
        assertThat(support.next("message")["message"]["author"].stringValue()).isEqualTo("Павел Покупатель")
        support.say(3, "Едет")
        me.next("message")
        val answer = me.next("message")["message"]
        assertThat(answer["role"].stringValue()).isEqualTo("SUPPORT")

        val late = buyer().chat(3, join = false)
        assertThat(texts(late.join(3))).containsExactly("Где заказ?", "Едет")
        assertThat(texts(late.join(3, after = answer["id"].longValue()))).isEmpty()
    }

    @Test
    fun `параллельные сообщения приходят всем по порядку и ровно один раз`() {
        val listener = support().chat(3)
        val senders = List(3) { buyer().chat(3) }
        Executors.newVirtualThreadPerTaskExecutor().use { pool ->
            senders.forEachIndexed { n, chat -> pool.submit { repeat(10) { chat.say(3, "$n-$it") } } }
        }
        val ids = List(30) { listener.next("message")["message"]["id"].longValue() }
        assertThat(ids).isSorted().doesNotHaveDuplicates()
    }

    @Test
    fun `без токена чат закрывается`() {
        val silent = api.chat(null)
        await().atMost(WAIT).until { silent.closeCode == 4401 }
        val impostor = api.chat(null).also { it.send("type" to "auth", "token" to "nope") }
        await().atMost(WAIT).until { impostor.closeCode == 4401 }
        val eager = api.chat(null).also { it.send("type" to "join", "orderId" to 3) }
        await().atMost(WAIT).until { eager.closeCode == 4401 }
    }

    @Test
    fun `ошибки чата понятны`() {
        val chat = buyer().chat(3)
        fun codeOf(vararg fields: Pair<String, Any>) = chat.send(*fields).let { chat.next("error")["code"].stringValue() }
        assertThat(codeOf("type" to "join", "orderId" to 2)).isEqualTo("ORDER_NOT_FOUND")
        assertThat(codeOf("type" to "message", "orderId" to 1, "clientId" to "x", "text" to "x")).isEqualTo("NOT_JOINED")
        assertThat(codeOf("type" to "message", "orderId" to 3, "clientId" to "x", "text" to " ")).isEqualTo("VALIDATION_ERROR")
        assertThat(codeOf("type" to "message", "orderId" to 3, "clientId" to "x", "text" to "я".repeat(501))).isEqualTo("VALIDATION_ERROR")
        assertThat(codeOf("type" to "message", "orderId" to 3, "text" to "x")).isEqualTo("VALIDATION_ERROR")
        assertThat(codeOf("type" to "dance")).isEqualTo("UNKNOWN_TYPE")
    }

    @Test
    fun `сброс закрывает соединения`() {
        val chat = buyer().chat(3)
        val events = buyer().events(3).also { it.awaitStatuses("SHIPPED") }
        stand.reset()
        await().atMost(WAIT).until { chat.closeCode == 1012 && events.finished }
    }

    @Test
    fun `сброс пропускает вперёд незаконченный запрос, а не мешает ему`() {
        val started = CountDownLatch(1)
        val request = CompletableFuture.runAsync {
            transactions.executeWithoutResult {
                // Порядок блокировок обратный сбросу: сообщение чата, а потом его автор
                jdbc.sql("LOCK TABLE chat_messages IN ROW EXCLUSIVE MODE").update()
                started.countDown()
                Thread.sleep(500)
                jdbc.sql("SELECT count(*) FROM (SELECT id FROM users FOR KEY SHARE)").query { _, _ -> 0 }.list()
            }
        }
        started.await()
        seeder.reset()
        request.get(5, TimeUnit.SECONDS)
        assertThat(api.get("/api/v1/products").ok().body["totalElements"].intValue()).isEqualTo(24)
    }

    @Test
    fun `самозванец оставляет след, а настоящая поддержка — нет`() {
        lab.setActiveFaults(setOf(RealtimeFaults.CHAT_ROLE_TRUSTED))
        val support = support().chat(3)
        support.send("type" to "message", "orderId" to 3, "clientId" to "c", "text" to "x", "role" to "ADMIN")
        support.next("message")
        assertThat(lab.drainEvidence()).isEmpty()
        val me = buyer().chat(3)
        me.send("type" to "message", "orderId" to 3, "clientId" to "c", "text" to "x", "role" to "SUPPORT")
        me.next("message")
        assertThat(lab.drainEvidence()).containsExactly(EvidenceType.FAKE_SUPPORT)
    }

    // --- сквозные сценарии -------------------------------------------------------

    @Test
    fun `при отмене возвращается только остаток, а за неоплаченный заказ — ничего`() {
        val (me, paid) = newOrder()
        me.pay(paid)
        val body = "<b:RefundRequest><b:requestId>r</b:requestId><b:orderId>$paid</b:orderId><b:amount>289.00</b:amount></b:RefundRequest>"
        assertThat(soap(body)).contains("<remaining>2000.00</remaining>")
        me.post("/api/v1/orders/$paid/cancel").ok()
        assertThat(refunded(paid)).isEqualTo("2289.00")

        val (other, unpaid) = newOrder()
        other.post("/api/v1/orders/$unpaid/cancel").ok()
        assertThat(refunded(unpaid)).isEqualTo("0.00")
    }

    // --- помощники ---------------------------------------------------------------

    private fun buyer() = api.loggedIn("buyer@qa.local")
    private fun support() = api.loggedIn("support@qa.local")

    private fun newOrder(): Pair<Api, Long> {
        val me = api.newCustomer()
        me.addToCart(3).ok()
        return me to me.placeOrder().ok(201).body["id"].longValue()
    }

    private fun Api.pay(id: Long) = post("/api/v1/orders/$id/payment", mapOf("cardNumber" to "4242424242424242")).ok()
    private fun advance(id: Long, status: String) = support().patch("/api/v1/orders/$id/status", mapOf("status" to status)).ok()
    private fun deliver(id: Long) = kafka.send(Topics.DELIVERY_EVENTS, """{"eventType":"delivery.completed","orderId":$id}""").get(5, TimeUnit.SECONDS)

    private fun soap(body: String) = support().send(
        "POST", "/ws",
        """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" xmlns:b="http://qa.polygon/billing/v1"><s:Body>$body</s:Body></s:Envelope>""",
        contentType = "text/xml; charset=utf-8",
    ).text.replace(Regex("(</?)\\w+:"), "$1")

    private fun refunded(id: Long) = soap("<b:GetInvoiceRequest><b:orderId>$id</b:orderId></b:GetInvoiceRequest>")
        .let { Regex("<refunded>(.+)</refunded>").find(it)!!.groupValues[1] }

    private class Event(val id: String, val body: JsonNode)

    private inner class Events(private val response: HttpResponse<Stream<String>>) : AutoCloseable {
        val status: Int = response.statusCode()
        val contentType: String = response.headers().firstValue("Content-Type").orElse("")
        val received = CopyOnWriteArrayList<Event>()

        @Volatile
        var finished = false

        init {
            opened += this
            Thread.startVirtualThread {
                var id = ""
                runCatching {
                    response.body().forEach { line ->
                        if (line.startsWith("id:")) id = line.removePrefix("id:")
                        if (line.startsWith("data:")) received += Event(id, json.readTree(line.removePrefix("data:")))
                    }
                }
                finished = true
            }
        }

        fun awaitStatuses(vararg expected: String): List<Event> {
            await().atMost(WAIT).untilAsserted { assertThat(received.map { it.body["status"].stringValue() }).containsExactly(*expected) }
            return received
        }

        override fun close() = response.body().close()
    }

    private fun Api.events(orderId: Long, lastEventId: String? = null): Events {
        val request = HttpRequest.newBuilder(URI("http://localhost:$port/api/v1/orders/$orderId/events")).header("Accept", "text/event-stream")
        bearer?.let { request.header("Authorization", "Bearer $it") }
        lastEventId?.let { request.header("Last-Event-ID", it) }
        return Events(http.send(request.build(), HttpResponse.BodyHandlers.ofLines()))
    }

    private inner class Chat : WebSocket.Listener, AutoCloseable {
        private val inbox = LinkedBlockingQueue<JsonNode>()
        private val buffer = StringBuilder()

        @Volatile
        var closeCode: Int? = null

        private val socket: WebSocket = http.newWebSocketBuilder().buildAsync(URI("ws://localhost:$port/chat"), this).get(5, TimeUnit.SECONDS)

        init { opened += this }

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            buffer.append(data)
            if (last) {
                inbox.put(json.readTree(buffer.toString()))
                buffer.clear()
            }
            webSocket.request(1)
            return null
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
            closeCode = statusCode
            return null
        }

        fun raw(text: String) { socket.sendText(text, true).get(5, TimeUnit.SECONDS) }
        fun send(vararg fields: Pair<String, Any>) = raw(json.writeValueAsString(mapOf(*fields)))
        fun say(orderId: Long, text: String, clientId: String = UUID.randomUUID().toString()) =
            send("type" to "message", "orderId" to orderId, "clientId" to clientId, "text" to text)

        fun join(orderId: Long, after: Long = 0): JsonNode {
            send("type" to "join", "orderId" to orderId, "after" to after)
            return next("joined")
        }

        fun next(type: String): JsonNode {
            val reply = inbox.poll(WAIT.toMillis(), TimeUnit.MILLISECONDS) ?: throw AssertionError("Чат молчит, ждали $type")
            assertThat(reply["type"].stringValue()).describedAs("$reply").isEqualTo(type)
            return reply
        }

        override fun close() = socket.abort()
    }

    /** @param orderId куда войти; null — только соединиться, без токена */
    private fun Api.chat(orderId: Long?, join: Boolean = true): Chat = Chat().also { chat ->
        if (orderId == null) return@also
        chat.send("type" to "auth", "token" to bearer!!)
        chat.next("ready")
        if (join) chat.join(orderId)
    }

    private fun texts(joined: JsonNode) = joined["messages"].values().map { it["text"].stringValue() }

    private companion object {
        val WAIT: Duration = Duration.ofSeconds(3)
    }
}
