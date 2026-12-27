package qa.shop

import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID

private val json = jacksonObjectMapper()

class Response(val status: Int, val text: String, private val raw: HttpResponse<String>) {
    val body: JsonNode by lazy { json.readTree(text) }
    val code: String? get() = body["code"]?.stringValue()
    fun header(name: String): String? = raw.headers().firstValue(name).orElse(null)

    fun ok(vararg expected: Int = intArrayOf(200, 201, 204)): Response {
        check(status in expected) { "Ожидали ${expected.toList()}, получили $status: $text" }
        return this
    }
}

/** Минимальный клиент для тестов: видит API так же, как внешний пользователь. */
class Api(private val baseUrl: String, private val token: String? = null) {

    val bearer: String? get() = token

    private val http = HttpClient.newHttpClient()

    fun get(path: String) = send("GET", path)
    fun post(path: String, body: Any? = null, headers: Map<String, String> = emptyMap()) = send("POST", path, body, headers)
    fun put(path: String, body: Any?, headers: Map<String, String> = emptyMap()) = send("PUT", path, body, headers)
    fun patch(path: String, body: Any?) = send("PATCH", path, body)
    fun delete(path: String) = send("DELETE", path)

    fun send(
        method: String, path: String, body: Any? = null, headers: Map<String, String> = emptyMap(), contentType: String = "application/json",
    ): Response {
        val payload = when (body) {
            null -> HttpRequest.BodyPublishers.noBody()
            is String -> HttpRequest.BodyPublishers.ofString(body)
            is ByteArray -> HttpRequest.BodyPublishers.ofByteArray(body)
            else -> HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))
        }
        val request = HttpRequest.newBuilder(URI("$baseUrl$path")).method(method, payload).header("Content-Type", contentType)
        headers.forEach { (name, value) -> request.header(name, value) }
        token?.let { request.header("Authorization", "Bearer $it") }
        val response = http.send(request.build(), HttpResponse.BodyHandlers.ofString())
        return Response(response.statusCode(), response.body(), response)
    }

    fun withToken(token: String) = Api(baseUrl, token)

    fun login(email: String, password: String = "Password1") = post("/api/v1/auth/login", mapOf("email" to email, "password" to password))

    fun loggedIn(email: String): Api = withToken(login(email).ok().body["accessToken"].stringValue())

    fun newCustomer(): Api {
        val email = "u-${UUID.randomUUID()}@qa.local"
        post("/api/v1/auth/register", mapOf("email" to email, "password" to "Password1", "name" to "Тест")).ok(201)
        return loggedIn(email)
    }

    fun addToCart(productId: Long, quantity: Int = 1) =
        post("/api/v1/cart/items", mapOf("productId" to productId, "quantity" to quantity))

    fun placeOrder(key: String? = null, address: String = "Москва") =
        post("/api/v1/orders", mapOf("address" to address), key?.let { mapOf("Idempotency-Key" to it) }.orEmpty())
}

fun q(value: String): String = URLEncoder.encode(value, Charsets.UTF_8)
