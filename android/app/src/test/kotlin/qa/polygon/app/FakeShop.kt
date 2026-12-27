package qa.polygon.app

import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList

/** Маленький магазин в памяти. Отвечает так же, как настоящий, но только на запросы приложения. */
class FakeShop : Dispatcher(), AutoCloseable {

    private class Order(val id: Int, val owner: String, val key: String?)

    private val server = MockWebServer()
    private val orders = CopyOnWriteArrayList(listOf(Order(2, "anna", null), Order(3, "buyer", null)))
    private val cart = mutableSetOf<String>()

    @Volatile var faults: Set<Fault> = emptySet()
    @Volatile var expired: String? = null

    val url: String
    val orderCount: Int get() = orders.size

    init {
        server.dispatcher = this
        server.start()
        url = server.url("").toString().removeSuffix("/")
    }

    @Synchronized
    override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath.removePrefix("/api/v1")
        val token = request.headers["Authorization"]?.removePrefix("Bearer ")
        val user = token?.substringBefore('-')
        return when {
            path == "/app/config" -> json(JSONArray(faults.map { it.fingerprint }))
            path == "/products" -> page(request.url.queryParameter("page")!!.toInt(), request.url.queryParameter("size")!!.toInt())
            path.startsWith("/products/") -> json(product(path.substringAfterLast('/').toInt()))
            path == "/auth/login" -> JSONObject(request.body!!.utf8()).let {
                if (it.getString("password") == "Password1") session(it.getString("email").substringBefore('@')) else problem(401, "Неверный email или пароль")
            }
            path == "/auth/refresh" -> session(JSONObject(request.body!!.utf8()).getString("refreshToken").substringBefore('-'), "2")
            user == null || token == expired -> problem(401, "Нужен токен")
            path == "/cart/items" -> json(JSONObject()).also { cart += user }
            path == "/cart" -> json(cartOf(user))
            path == "/orders" && request.method == "POST" -> place(user, request.headers["Idempotency-Key"])
            path == "/orders" -> json(JSONObject().put("content", JSONArray(orders.filter { it.owner == user }.map(::orderJson))))
            else -> orders.find { it.owner == user && it.id == path.substringAfterLast('/').toInt() }?.let { json(orderJson(it)) } ?: problem(404, "Нет заказа")
        }
    }

    private fun place(user: String, key: String?): MockResponse {
        orders.find { it.owner == user && key != null && it.key == key }?.let { return json(orderJson(it)) }
        if (!cart.remove(user)) return problem(409, "Корзина пуста")
        return json(orderJson(Order(orders.size + 2, user, key).also { orders += it }), 201)
    }

    private fun page(page: Int, size: Int) = json(
        JSONObject().put("totalPages", (PRODUCTS + size - 1) / size)
            .put("content", JSONArray((1..PRODUCTS).drop(page * size).take(size).map(::product)))
    )

    private fun product(id: Int) = JSONObject().put("id", id).put("name", "Товар $id").put("description", "Описание $id").put("price", 499.5)
    private fun orderJson(order: Order) = JSONObject().put("id", order.id).put("status", "NEW").put("total", 798.5)

    private fun cartOf(user: String): JSONObject {
        val items = if (user in cart) listOf(JSONObject().put("name", "Товар 1").put("quantity", 1)) else emptyList()
        return JSONObject().put("items", JSONArray(items)).put("total", 798.5)
    }

    private fun session(user: String, version: String = "1") = json(JSONObject().put("accessToken", "$user-$version").put("refreshToken", "$user-refresh"))
    private fun problem(status: Int, detail: String) = json(JSONObject().put("detail", detail), status)
    private fun json(body: Any, status: Int = 200) =
        MockResponse.Builder().code(status).setHeader("Content-Type", "application/json").body(body.toString()).build()

    override fun close() = server.close()

    companion object {
        const val PRODUCTS = 24
    }
}
