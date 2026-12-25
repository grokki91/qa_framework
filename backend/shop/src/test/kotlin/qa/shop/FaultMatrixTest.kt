package qa.shop

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.Test
import qa.lab.core.ShopFaults
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Осторожно, спойлеры: здесь по одной эталонной проверке на каждый дефект.
 *
 * Тест доказывает три вещи: исправная версия проходит все проверки; каждый дефект ловится
 * своей проверкой; дефект не задевает чужие требования, то есть найти его можно однозначно.
 */
class FaultMatrixTest : ShopTestBase() {

    private val probes: Map<String, () -> Unit> = mapOf(
        ShopFaults.DUPLICATE_EMAIL_CASE to {
            val body = mapOf("email" to "BUYER@qa.local", "password" to "Password1", "name" to "Дубль")
            assertThat(api.post("/api/v1/auth/register", body).status).isEqualTo(409)
        },
        ShopFaults.MASS_ASSIGNMENT to {
            val me = api.newCustomer()
            assertThat(me.patch("/api/v1/users/me", mapOf("name" to "Новое", "role" to "ADMIN")).ok().body["role"].stringValue())
                .isEqualTo("CUSTOMER")
        },
        ShopFaults.LOGIN_ENUMERATION to {
            val unknown = api.login("nobody@qa.local")
            val wrongPassword = api.login("buyer@qa.local", "Wrong-pass1")
            assertThat(unknown.status).isEqualTo(401)
            assertThat(unknown.text).isEqualTo(wrongPassword.text)
        },
        ShopFaults.REFRESH_REUSE to {
            val first = api.login("buyer@qa.local").ok().body["refreshToken"].stringValue()
            api.post("/api/v1/auth/refresh", mapOf("refreshToken" to first)).ok()
            assertThat(api.post("/api/v1/auth/refresh", mapOf("refreshToken" to first)).status).isEqualTo(401)
        },
        ShopFaults.LOGOUT_KEEPS_SESSION to {
            val token = api.login("buyer@qa.local").ok().body["refreshToken"].stringValue()
            api.post("/api/v1/auth/logout", mapOf("refreshToken" to token)).ok(204)
            assertThat(api.post("/api/v1/auth/refresh", mapOf("refreshToken" to token)).status).isEqualTo(401)
        },
        ShopFaults.PAGINATION_GAP to {
            val pages = (0..2).flatMap { api.get("/api/v1/products?page=$it&size=10").ok().body["content"].values() }
            assertThat(pages.map { it["id"].longValue() }).hasSize(24).doesNotHaveDuplicates()
        },
        ShopFaults.PRICE_BOUNDARY to {
            val found = api.get("/api/v1/products?minPrice=690&maxPrice=690").ok().body
            assertThat(found["totalElements"].intValue()).isEqualTo(2)
        },
        ShopFaults.SORT_AS_TEXT to {
            val prices = api.get("/api/v1/products?sort=price&size=100").ok().body["content"].values().map { it["price"].decimalValue() }
            assertThat(prices).isSorted()
        },
        ShopFaults.ERROR_LEAK to {
            val response = api.get("/api/v1/products?sort=rating")
            assertThat(response.status).isEqualTo(400)
            assertThat(response.text).doesNotContain("SELECT", "trace")
        },
        ShopFaults.LOST_UPDATE to {
            val admin = api.loggedIn("admin@qa.local")
            val etag = admin.get("/api/v1/products/3").header("ETag")!!
            val body = mapOf("sku" to "EL-1003", "name" to "Мышь", "category" to "electronics", "price" to 2000, "stock" to 5)
            admin.put("/api/v1/products/3", body, mapOf("If-Match" to etag)).ok()
            assertThat(admin.put("/api/v1/products/3", body, mapOf("If-Match" to etag)).status).isEqualTo(412)
        },
        ShopFaults.PATCH_QUANTITY to {
            val me = api.newCustomer()
            me.addToCart(3).ok()
            assertThat(me.patch("/api/v1/cart/items/3", mapOf("quantity" to -1)).status).isEqualTo(400)
        },
        ShopFaults.DISCOUNT_TRUNCATED to {
            val me = api.newCustomer()
            me.addToCart(18).ok() // 99.99 × 10% = 9.999
            val cart = me.put("/api/v1/cart/coupon", mapOf("code" to "WELCOME10")).ok().body
            assertThat(cart["discount"].decimalValue()).isEqualByComparingTo("10.00")
        },
        ShopFaults.EXPIRED_COUPON to {
            val me = api.newCustomer()
            me.addToCart(3).ok()
            assertThat(me.put("/api/v1/cart/coupon", mapOf("code" to "SUMMER24")).status).isEqualTo(422)
        },
        ShopFaults.FREE_DELIVERY_BOUNDARY to {
            val me = api.newCustomer()
            assertThat(me.addToCart(6).ok().body["deliveryFee"].decimalValue()).isEqualByComparingTo("0")
        },
        ShopFaults.STOCK_RACE to {
            val buyers = List(4) { api.newCustomer().also { it.addToCart(LIMITED).ok() } }
            val statuses = inParallel(buyers.map { { it.placeOrder().status } })
            assertThat(statuses.count { it == 201 }).isEqualTo(1)
        },
        ShopFaults.IDEMPOTENCY_TTL to {
            val me = api.newCustomer()
            val key = UUID.randomUUID().toString()
            me.addToCart(3).ok()
            val first = me.placeOrder(key).ok(201).body["id"].longValue()
            me.addToCart(3).ok()
            Thread.sleep(300)
            assertThat(me.placeOrder(key).ok().body["id"].longValue()).isEqualTo(first)
        },
        ShopFaults.FOREIGN_ORDER to {
            assertThat(api.loggedIn("buyer@qa.local").get("/api/v1/orders/2").status).isEqualTo(404)
        },
        ShopFaults.CANCEL_SHIPPED to {
            assertThat(api.loggedIn("buyer@qa.local").post("/api/v1/orders/3/cancel").status).isEqualTo(409)
        },
        ShopFaults.STOCK_NOT_RETURNED to {
            val me = api.newCustomer()
            me.addToCart(12, 2).ok()
            val id = me.placeOrder().ok(201).body["id"].longValue()
            me.post("/api/v1/orders/$id/cancel").ok()
            assertThat(api.get("/api/v1/products/12").body["stock"].intValue()).isEqualTo(15)
        },
        ShopFaults.PRICE_NOT_FROZEN to {
            val me = api.newCustomer()
            me.addToCart(3).ok()
            val id = me.placeOrder().ok(201).body["id"].longValue()
            val admin = api.loggedIn("admin@qa.local")
            val etag = admin.get("/api/v1/products/3").header("ETag")!!
            val body = mapOf("sku" to "EL-1003", "name" to "Мышь", "category" to "electronics", "price" to 9999, "stock" to 5)
            admin.put("/api/v1/products/3", body, mapOf("If-Match" to etag)).ok()
            assertThat(me.get("/api/v1/orders/$id").ok().body["items"][0]["unitPrice"].decimalValue()).isEqualByComparingTo("1990.00")
        },
    )

    @Test
    fun `у каждого дефекта есть эталонная проверка`() {
        assertThat(probes.keys).isEqualTo(ShopFaults.ALL)
    }

    @TestFactory
    fun `исправная версия проходит все проверки`() = probes.map { (fault, probe) ->
        DynamicTest.dynamicTest(fault) {
            cleanWorld()
            probe()
        }
    }

    @TestFactory
    fun `каждый дефект ловится своей проверкой и только ею`() = ShopFaults.ALL.map { active ->
        DynamicTest.dynamicTest(active) {
            cleanWorld()
            lab.setActiveFaults(setOf(active))
            assertThatThrownBy { probes.getValue(active)() }.isInstanceOfAny(AssertionError::class.java, IllegalStateException::class.java)

            for ((other, probe) in probes) {
                if (other == active) continue
                seeder.reset()
                try {
                    probe()
                } catch (e: Throwable) {
                    throw AssertionError("Дефект $active сломал чужую проверку $other", e)
                }
            }
        }
    }

    private fun <T> inParallel(tasks: List<() -> T>): List<T> =
        Executors.newVirtualThreadPerTaskExecutor().use { pool ->
            pool.invokeAll(tasks.map { Callable { it() } }).map { it.get() }
        }

    private companion object {
        const val LIMITED = 24L
    }
}
