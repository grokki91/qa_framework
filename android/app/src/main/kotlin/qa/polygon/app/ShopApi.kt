package qa.polygon.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.math.BigDecimal
import java.time.Duration

data class Product(val id: Long, val name: String, val description: String, val price: BigDecimal)
data class ProductPage(val products: List<Product>, val isLast: Boolean)
data class CartItem(val name: String, val quantity: Int)
data class Cart(val items: List<CartItem>, val total: BigDecimal)
data class Order(val id: Long, val status: String, val total: BigDecimal)

/** Магазин ответил отказом. Обрыв связи — это обычный IOException. */
class ShopException(val status: Int, message: String) : Exception(message)

/** Клиент REST API магазина. */
class ShopApi(var baseUrl: String, private val storage: Storage) {

    private val http = OkHttpClient.Builder().callTimeout(Duration.ofSeconds(10)).build()
    private val refreshing = Mutex()

    fun isOn(fault: Fault) = fault.fingerprint in storage.faults

    /** Каждый экран вызывает это перед загрузкой данных: дефект действует сразу, без перезапуска приложения. */
    suspend fun refreshFaults() {
        try {
            storage.faults = JSONArray(send("GET", "/api/v1/app/config")).strings().toSet()
        } catch (_: IOException) {
            // Без связи действует то, что было известно раньше
        } catch (_: ShopException) {
            // Магазин прошлой версии: дефектов приложения в нём нет
        }
    }

    suspend fun products(page: Int): ProductPage {
        val json = JSONObject(send("GET", "/api/v1/products?size=$PAGE_SIZE&page=$page"))
        return ProductPage(parseProducts(json.getJSONArray("content")), page + 1 >= json.getInt("totalPages"))
    }

    suspend fun product(id: Long): Product = parseProduct(JSONObject(send("GET", "/api/v1/products/$id")))

    suspend fun login(email: String, password: String) = saveSession(
        send("POST", "/api/v1/auth/login", JSONObject().put("email", email).put("password", password))
    )

    suspend fun addToCart(productId: Long) {
        authorized("POST", "/api/v1/cart/items", JSONObject().put("productId", productId).put("quantity", 1))
    }

    suspend fun cart(): Cart {
        val json = JSONObject(authorized("GET", "/api/v1/cart"))
        return Cart(json.getJSONArray("items").objects().map { CartItem(it.getString("name"), it.getInt("quantity")) }, json.money("total"))
    }

    suspend fun placeOrder(address: String, comment: String, idempotencyKey: String?): Order {
        val body = JSONObject().put("address", address).put("comment", comment.ifBlank { null })
        return parseOrder(JSONObject(authorized("POST", "/api/v1/orders", body, idempotencyKey)))
    }

    suspend fun orders(): List<Order> = parseOrders(JSONObject(authorized("GET", "/api/v1/orders?size=100")).getJSONArray("content"))

    suspend fun order(id: Long): Order = parseOrder(JSONObject(authorized("GET", "/api/v1/orders/$id")))

    /** Access-токен живёт 15 минут. Когда он истёк, запрос повторяется с новым. */
    private suspend fun authorized(method: String, path: String, body: JSONObject? = null, idempotencyKey: String? = null): String {
        val token = storage.accessToken ?: throw ShopException(401, "Нужен вход")
        return try {
            send(method, path, body, token, idempotencyKey)
        } catch (e: ShopException) {
            if (e.status != 401) throw e
            send(method, path, body, freshToken(token), idempotencyKey)
        }
    }

    /** Refresh-токен одноразовый, поэтому обновляет его только один запрос, остальные ждут. */
    private suspend fun freshToken(expired: String): String = refreshing.withLock {
        val current = storage.accessToken
        if (current != null && current != expired) return current
        val refreshToken = storage.refreshToken ?: throw ShopException(401, "Нужен вход")
        try {
            saveSession(send("POST", "/api/v1/auth/refresh", JSONObject().put("refreshToken", refreshToken)))
        } catch (e: ShopException) {
            storage.clearSession()
            throw e
        }
        checkNotNull(storage.accessToken)
    }

    private fun saveSession(response: String) = JSONObject(response).let {
        storage.saveSession(it.getString("accessToken"), it.getString("refreshToken"))
    }

    private suspend fun send(method: String, path: String, body: JSONObject? = null, token: String? = null, idempotencyKey: String? = null): String =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(baseUrl + path)
                .method(method, body?.toString()?.toRequestBody(JSON))
            token?.let { request.header("Authorization", "Bearer $it") }
            idempotencyKey?.let { request.header("Idempotency-Key", it) }
            http.newCall(request.build()).execute().use { response ->
                val text = response.body.string()
                if (!response.isSuccessful) throw ShopException(response.code, problem(text) ?: "Магазин ответил ошибкой ${response.code}")
                text
            }
        }

    private fun problem(text: String): String? = runCatching { JSONObject(text).getString("detail") }.getOrNull()

    private companion object {
        const val PAGE_SIZE = 20
        val JSON = "application/json".toMediaType()
    }
}

fun parseProducts(array: JSONArray) = array.objects().map(::parseProduct)
fun parseOrders(array: JSONArray) = array.objects().map(::parseOrder)

private fun parseProduct(json: JSONObject) =
    Product(json.getLong("id"), json.getString("name"), json.getString("description"), json.money("price"))

private fun parseOrder(json: JSONObject) = Order(json.getLong("id"), json.getString("status"), json.money("total"))

private fun JSONObject.money(name: String): BigDecimal = BigDecimal(getString(name)).setScale(2)
private fun JSONArray.objects(): List<JSONObject> = List(length(), ::getJSONObject)
private fun JSONArray.strings(): List<String> = List(length(), ::getString)
