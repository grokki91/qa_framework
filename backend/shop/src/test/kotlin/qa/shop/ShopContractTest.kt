package qa.shop

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import qa.lab.core.AppFaults
import qa.lab.core.EvidenceType
import qa.lab.core.FlagName
import qa.lab.core.ShopFaults
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Поведение исправной версии, которое не покрыто матрицей дефектов, и работа механики тренажёра. */
class ShopContractTest : ShopTestBase() {

    @ParameterizedTest
    @CsvSource(
        "email,not-an-email", "email,''", "password,short1", "password,onlyletters", "password,1234567890", "name,''",
    )
    fun `регистрация проверяет поля`(field: String, value: String) {
        val body = mutableMapOf("email" to "new@qa.local", "password" to "Password1", "name" to "Имя").also { it[field] = value }
        val response = api.post("/api/v1/auth/register", body)

        assertThat(response.status).isEqualTo(400)
        assertThat(response.code).isEqualTo("VALIDATION_ERROR")
        assertThat(response.header("Content-Type")).startsWith("application/problem+json")
        assertThat(response.body["errors"].values().map { it["field"].stringValue() }).contains(field)
    }

    @Test
    fun `ответ регистрации не содержит пароль и служебные поля`() {
        val body = mapOf("email" to "New@QA.local", "password" to "Password1", "name" to "Имя", "role" to "ADMIN")
        val user = api.post("/api/v1/auth/register", body).ok(201).body

        assertThat(user.propertyNames()).containsExactlyInAnyOrder("id", "email", "name", "phone", "role", "createdAt")
        assertThat(user["email"].stringValue()).isEqualTo("new@qa.local")
        assertThat(user["role"].stringValue()).isEqualTo("CUSTOMER")
    }

    @Test
    fun `закрытые методы требуют токен, а админские — роль`() {
        val buyer = api.loggedIn("buyer@qa.local")
        val product = mapOf("sku" to "X", "name" to "X", "category" to "x", "price" to 1, "stock" to 1)

        for (path in listOf("/api/v1/cart", "/api/v1/orders", "/api/v1/users/me", "/api/v1/admin/summary")) {
            val response = api.get(path)
            assertThat(response.status).describedAs(path).isEqualTo(401)
            assertThat(response.code).isEqualTo("UNAUTHORIZED")
        }
        assertThat(api.withToken("broken").get("/api/v1/cart").status).isEqualTo(401)
        assertThat(buyer.get("/api/v1/admin/summary").status).isEqualTo(403)
        assertThat(buyer.post("/api/v1/products", product).status).isEqualTo(403)
        assertThat(buyer.patch("/api/v1/orders/2/status", mapOf("status" to "ASSEMBLING")).status).isEqualTo(403)
        assertThat(api.loggedIn("admin@qa.local").get("/api/v1/admin/summary").ok().body["orders"].intValue()).isEqualTo(3)
    }

    @ParameterizedTest
    @CsvSource(
        "/api/v1/products?size=0,400", "/api/v1/products?size=101,400", "/api/v1/products?page=-1,400",
        "/api/v1/products?page=abc,400", "/api/v1/products?minPrice=5&maxPrice=1,400", "/api/v1/products/9999,404",
        "/api/v1/products/7,404", "/api/v1/products/abc,400",
    )
    fun `каталог отвечает понятной ошибкой`(path: String, status: Int) {
        val response = api.get(path)
        assertThat(response.status).isEqualTo(status)
        assertThat(response.code).isNotBlank()
        assertThat(response.header("Content-Type")).startsWith("application/problem+json")
    }

    @Test
    fun `поиск не зависит от регистра и не понимает подстановочные символы`() {
        fun total(query: String) = api.get("/api/v1/products?q=${q(query)}").ok().body["totalElements"].intValue()

        assertThat(total("КНИГА")).isEqualTo(4)
        assertThat(total("%")).isEqualTo(1) // «Скидка 100% серьёзности»
        assertThat(total("_")).isZero()
        assertThat(total("' OR 1=1 --")).isZero()
    }

    @Test
    fun `приложение узнаёт о своих дефектах, но не об остальных и не по названию`() {
        assertThat(api.get("/api/v1/app/config").ok().body.size()).isZero()
        lab.setActiveFaults(setOf(AppFaults.DOUBLE_TAP, ShopFaults.STOCK_RACE))
        val config = api.get("/api/v1/app/config").ok()
        assertThat(config.body.values().map { it.stringValue() }).containsExactly("be8921ee")
        assertThat(config.text).doesNotContain("tap")
    }

    @Test
    fun `двойная отправка заказа из приложения оставляет след`() {
        lab.setActiveFaults(setOf(AppFaults.DOUBLE_TAP))
        val me = api.newCustomer()
        assertThat(me.placeOrder().code).isEqualTo("CART_EMPTY")
        assertThat(lab.drainEvidence()).isEmpty()
        me.addToCart(3).ok()
        me.placeOrder().ok(201)
        assertThat(me.placeOrder().code).isEqualTo("CART_EMPTY")
        assertThat(lab.drainEvidence()).containsExactly(EvidenceType.APP_DOUBLE_TAP)
    }

    @Test
    fun `обновление товара требует If-Match`() {
        val admin = api.loggedIn("admin@qa.local")
        val body = mapOf("sku" to "EL-1003", "name" to "Мышь", "category" to "electronics", "price" to 2000, "stock" to 5)

        assertThat(admin.put("/api/v1/products/3", body).status).isEqualTo(428)
        assertThat(admin.put("/api/v1/products/3", body + ("sku" to "EL-1001"), mapOf("If-Match" to "*")).code).isEqualTo("SKU_TAKEN")
        assertThat(admin.post("/api/v1/products", body + ("price" to 1.999)).status).isEqualTo(400)
    }

    @Test
    fun `корзина складывает количество и проверяет пределы`() {
        val me = api.newCustomer()
        me.addToCart(18, 60).ok()

        assertThat(me.addToCart(18, 40).code).isEqualTo("INVALID_QUANTITY")
        assertThat(me.addToCart(18, 39).ok().body["items"][0]["quantity"].intValue()).isEqualTo(99)
        assertThat(me.addToCart(24, 2).code).isEqualTo("INSUFFICIENT_STOCK")
        assertThat(me.addToCart(7).code).isEqualTo("PRODUCT_NOT_FOUND")
        assertThat(me.post("/api/v1/cart/items", """{"productId":3,"quantity":2.7}""").status).isEqualTo(400)
        assertThat(me.patch("/api/v1/cart/items/3", mapOf("quantity" to 1)).code).isEqualTo("CART_ITEM_NOT_FOUND")
    }

    @Test
    fun `купон с минимальной суммой перестаёт действовать, когда корзина уменьшилась`() {
        val me = api.newCustomer()
        me.addToCart(1).ok()
        assertThat(me.put("/api/v1/cart/coupon", mapOf("code" to "BIG25")).code).isEqualTo("COUPON_MIN_TOTAL")
        me.patch("/api/v1/cart/items/1", mapOf("quantity" to 2)).ok()
        assertThat(me.put("/api/v1/cart/coupon", mapOf("code" to "BIG25")).ok().body["discount"].decimalValue()).isEqualByComparingTo("2495.00")
        assertThat(me.patch("/api/v1/cart/items/1", mapOf("quantity" to 1)).ok().body["discount"].decimalValue()).isEqualByComparingTo("0")
        assertThat(me.put("/api/v1/cart/coupon", mapOf("code" to "NOPE")).status).isEqualTo(404)
    }

    @Test
    fun `заказ проходит весь путь до доставки`() {
        val me = api.newCustomer()
        val support = api.loggedIn("support@qa.local")
        assertThat(me.placeOrder().code).isEqualTo("CART_EMPTY")

        me.addToCart(12, 2).ok()
        val created = me.post("/api/v1/orders", mapOf("address" to "Тверь", "comment" to "Личное")).ok(201)
        val path = "/api/v1/orders/${created.body["id"].longValue()}"
        assertThat(created.header("Location")).isEqualTo(path)
        assertThat(created.body["total"].decimalValue()).isEqualByComparingTo("4200.00")
        assertThat(api.get("/api/v1/products/12").body["stock"].intValue()).isEqualTo(13)
        assertThat(me.get("/api/v1/cart").body["items"].size()).isZero()

        assertThat(me.post("$path/payment", mapOf("cardNumber" to "4000000000000002")).status).isEqualTo(402)
        assertThat(support.patch("$path/status", mapOf("status" to "PAID")).status).isEqualTo(409)
        assertThat(me.post("$path/payment", mapOf("cardNumber" to "4242424242424242")).ok().body["status"].stringValue()).isEqualTo("PAID")
        assertThat(me.post("$path/payment", mapOf("cardNumber" to "4242424242424242")).status).isEqualTo(409)
        assertThat(support.patch("$path/status", mapOf("status" to "SHIPPED")).status).isEqualTo(409)
        for (status in listOf("ASSEMBLING", "SHIPPED", "DELIVERED")) {
            assertThat(support.patch("$path/status", mapOf("status" to status)).ok().body["comment"].isNull).isTrue()
        }
        assertThat(support.get(path).ok().body["comment"].isNull).isTrue()
        assertThat(me.get(path).ok().body["comment"].stringValue()).isEqualTo("Личное")
        assertThat(me.get("/api/v1/orders?status=DELIVERED").ok().body["totalElements"].intValue()).isEqualTo(1)
    }

    @Test
    fun `ключ идемпотентности защищает от параллельных повторов и чужого тела`() {
        val me = api.newCustomer()
        me.addToCart(3).ok()
        val key = UUID.randomUUID().toString()
        val responses = Executors.newVirtualThreadPerTaskExecutor().use { pool ->
            pool.invokeAll(List(5) { Callable { me.placeOrder(key) } }).map { it.get() }
        }
        assertThat(responses.map { it.ok().body["id"].longValue() }.toSet()).hasSize(1)
        assertThat(responses.count { it.status == 201 }).isEqualTo(1)
        assertThat(me.placeOrder(key, address = "Другой адрес").code).isEqualTo("IDEMPOTENCY_KEY_REUSED")

        val other = api.newCustomer()
        other.addToCart(3).ok()
        assertThat(other.placeOrder(key).status).isEqualTo(201)
    }

    @Test
    fun `сброс закрыт токеном, а токены готовых пользователей его переживают`() {
        val buyer = api.loggedIn("buyer@qa.local")
        val stranger = api.newCustomer()

        assertThat(api.post("/internal/lab/reset").status).isEqualTo(404)
        api.post("/internal/lab/reset", headers = mapOf("X-Lab-Token" to "lab-internal")).ok(204)

        assertThat(buyer.get("/api/v1/users/me").status).isEqualTo(200)
        assertThat(stranger.get("/api/v1/users/me").status).isEqualTo(401)
    }

    @Test
    fun `дефекты оставляют следы и раскрывают флаги`() {
        lab.setFlags(mapOf(FlagName.FOREIGN_ORDER to "QA{order}", FlagName.ERROR_LEAK to "QA{leak}"))
        seeder.reset()
        lab.setActiveFaults(ShopFaults.ALL - ShopFaults.STOCK_NOT_RETURNED)

        assertThat(api.loggedIn("buyer@qa.local").get("/api/v1/orders/2").ok().text).contains("QA{order}")
        assertThat(api.get("/api/v1/products?sort=rating").ok(500).text).contains("QA{leak}")

        val token = api.login("buyer@qa.local").ok().body["refreshToken"].stringValue()
        api.post("/api/v1/auth/logout", mapOf("refreshToken" to token)).ok()
        api.post("/api/v1/auth/refresh", mapOf("refreshToken" to token)).ok()
        assertThat(lab.drainEvidence()).containsExactly(EvidenceType.ZOMBIE_SESSION)

        val me = api.newCustomer()
        me.patch("/api/v1/users/me", mapOf("role" to "ADMIN")).ok()
        me.get("/api/v1/admin/summary").ok()
        assertThat(lab.drainEvidence()).containsExactly(EvidenceType.SELF_MADE_ADMIN)

        me.addToCart(3).ok()
        me.put("/api/v1/cart/coupon", mapOf("code" to "SUMMER24")).ok()
        me.placeOrder().ok(201)
        assertThat(lab.drainEvidence()).containsExactly(EvidenceType.EXPIRED_COUPON_ORDER)

        me.addToCart(3).ok()
        me.patch("/api/v1/cart/items/3", mapOf("quantity" to -5)).ok()
        me.placeOrder().ok(201)
        assertThat(lab.drainEvidence()).containsExactly(EvidenceType.NON_POSITIVE_TOTAL)
    }

    @Test
    fun `сотрудник видит заказы всех покупателей, но не больше, чем раньше`() {
        fun ids(page: Response) = page.ok().body["content"].values().map { it["id"].longValue() }
        val support = api.loggedIn("support@qa.local")
        val all = support.get("/api/v1/support/orders").ok().body
        assertThat(ids(support.get("/api/v1/support/orders"))).containsExactly(3L, 2L, 1L)
        assertThat(all["content"][0].propertyNames()).containsExactlyInAnyOrder("id", "status", "total", "createdAt")
        assertThat(ids(support.get("/api/v1/support/orders?status=PAID"))).containsExactly(2L)
        assertThat(ids(support.get("/api/v1/support/orders?size=2&page=1"))).containsExactly(1L)
        api.loggedIn("admin@qa.local").get("/api/v1/support/orders").ok()

        assertThat(api.get("/api/v1/support/orders").status).isEqualTo(401)
        assertThat(api.loggedIn("buyer@qa.local").get("/api/v1/support/orders").status).isEqualTo(403)
        assertThat(support.get("/api/v1/orders").ok().body["totalElements"].intValue()).isZero()
    }

    @Test
    fun `номер действия возвращается в ответе, а негодный заменяется новым`() {
        fun echo(id: String) = api.send("GET", "/api/v1/products/1", headers = mapOf("X-Correlation-Id" to id)).header("X-Correlation-Id")
        assertThat(echo("my-action.1")).isEqualTo("my-action.1")
        assertThat(echo("две строки".let(::q))).isNotBlank().doesNotContain("%")
        assertThat(echo("a".repeat(65))).hasSize(36)
        assertThat(api.get("/api/v1/orders").header("X-Correlation-Id")).describedAs("отказ 401").hasSize(36)
    }

    @Test
    fun `описание API доступно и не выдаёт секретов тренажёра`() {
        val docs = api.get("/v3/api-docs").ok().text
        assertThat(docs).contains("/api/v1/orders").doesNotContain("/internal/lab", "roleSelfAssigned")
        assertThat(api.get("/v3/api-docs").body["components"]["schemas"]["UpdateProfileRequest"]["properties"].propertyNames())
            .containsExactlyInAnyOrder("name", "phone")
    }
}
