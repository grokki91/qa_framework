package qa.polygon.support

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.stream.Stream

/** Поток статусов заказа (SSE). Закрывайте его: `OrderStream(...).use { ... }`. */
class OrderStream(accessToken: String, orderId: Long, lastEventId: String? = null) : AutoCloseable {

    data class Event(val id: String, val data: JsonNode) {
        val status: String get() = data["status"].asText()
    }

    private val events = LinkedBlockingQueue<Event>()
    private val response: HttpResponse<Stream<String>>

    init {
        val baseUrl = System.getenv("SHOP_URL") ?: "http://localhost:8080"
        val request = HttpRequest.newBuilder(URI("$baseUrl/api/v1/orders/$orderId/events"))
            .header("Authorization", "Bearer $accessToken").header("Accept", "text/event-stream")
        if (lastEventId != null) request.header("Last-Event-ID", lastEventId)
        response = HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofLines())
        Thread(::read).apply { isDaemon = true }.start()
    }

    val statusCode: Int get() = response.statusCode()

    /** Следующее событие. Предел ожидания обязателен: без него тест на потерянное событие зависнет, а не упадёт. */
    fun next(): Event = events.poll(5, TimeUnit.SECONDS) ?: throw AssertionError("За 5 секунд событий не было")

    override fun close() = response.body().close()

    private fun read() {
        var id = ""
        runCatching {
            response.body().forEach { line ->
                if (line.startsWith("id:")) id = line.removePrefix("id:").trim()
                if (line.startsWith("data:")) events += Event(id, ObjectMapper().readTree(line.removePrefix("data:")))
            }
        }
    }
}
