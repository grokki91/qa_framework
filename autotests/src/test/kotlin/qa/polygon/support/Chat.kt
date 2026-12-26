package qa.polygon.support

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.util.concurrent.CompletionStage
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Соединение с чатом поддержки (WebSocket). Вход по токену уже выполнен. */
class Chat(accessToken: String) : AutoCloseable {

    private val replies = LinkedBlockingQueue<JsonNode>()
    private val socket: WebSocket

    init {
        val baseUrl = System.getenv("SHOP_URL") ?: "http://localhost:8080"
        socket = HttpClient.newHttpClient().newWebSocketBuilder()
            .buildAsync(URI(baseUrl.replaceFirst("http", "ws") + "/chat"), Listener()).get(5, TimeUnit.SECONDS)
        send(mapOf("type" to "auth", "token" to accessToken))
        next("ready")
    }

    fun send(message: Map<String, Any>) {
        socket.sendText(ObjectMapper().writeValueAsString(message), true).get(5, TimeUnit.SECONDS)
    }

    fun join(orderId: Long): JsonNode {
        send(mapOf("type" to "join", "orderId" to orderId))
        return next("joined")
    }

    /** Следующий ответ сервера. Падает, если его нет 5 секунд или пришло не то. */
    fun next(type: String): JsonNode {
        val reply = replies.poll(5, TimeUnit.SECONDS) ?: throw AssertionError("Чат молчит, ждали $type")
        check(reply["type"].asText() == type) { "Ждали $type, пришло $reply" }
        return reply
    }

    override fun close() = socket.abort()

    private inner class Listener : WebSocket.Listener {
        private val text = StringBuilder()

        /** Длинное сообщение приходит частями. */
        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            text.append(data)
            if (last) {
                replies.put(ObjectMapper().readTree(text.toString()))
                text.setLength(0)
            }
            webSocket.request(1)
            return null
        }
    }
}
