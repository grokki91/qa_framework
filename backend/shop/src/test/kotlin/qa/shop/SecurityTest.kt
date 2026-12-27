package qa.shop

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import qa.lab.core.EvidenceType
import qa.lab.core.FlagName
import qa.lab.core.SecurityFaults
import qa.shop.lab.DataSeeder
import qa.shop.links.InternalSettings
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Осторожно, спойлеры: эталонные проверки лаборатории безопасности. */
class SecurityTest : ShopTestBase() {

    @Autowired lateinit var settings: InternalSettings
    @Autowired lateinit var jdbc: JdbcClient

    private val probes: Map<String, () -> Unit> = mapOf(
        SecurityFaults.JWT_UNSIGNED to {
            assertThat(api.withToken(unsigned(DataSeeder.ADMIN.toString())).get("/api/v1/users/me").status).isEqualTo(401)
        },
        SecurityFaults.JWT_WEAK_KEY to {
            val (header, payload, signature) = buyer().bearer!!.split(".")
            assertThat(hmac("$header.$payload", "sunshine")).isNotEqualTo(signature)
        },
        SecurityFaults.LOGIN_BRUTEFORCE to {
            repeat(5) { assertThat(api.login("anna@qa.local", "Wrong-pass1").status).isEqualTo(401) }
            assertThat(api.login("anna@qa.local").code).isEqualTo("TOO_MANY_ATTEMPTS")
        },
        SecurityFaults.PASSWORD_KEEPS_SESSIONS to {
            val session = api.login("buyer@qa.local").ok().body
            val me = api.withToken(session["accessToken"].stringValue())
            me.post("/api/v1/users/me/password", mapOf("currentPassword" to "Password1", "newPassword" to "Password2")).ok(204)
            assertThat(api.post("/api/v1/auth/refresh", mapOf("refreshToken" to session["refreshToken"].stringValue())).status).isEqualTo(401)
        },
        SecurityFaults.SQL_INJECTION to {
            val found = api.get("/api/v1/products?category=${q("x' OR '1'='1")}").ok().body
            assertThat(found["totalElements"].intValue()).isZero()
        },
        SecurityFaults.XXE to {
            assertThat(buyer().import(listWithEntity("file:///srv/shop/documents/oferta.txt")).status).isEqualTo(400)
        },
        SecurityFaults.STORED_XSS to {
            buyer().review(3, "<script>alert(1)</script>").ok(201)
            assertThat(api.get("/storefront/products/3").ok().text).contains("&lt;script&gt;").doesNotContain("<script>")
        },
        SecurityFaults.UPLOAD_TYPE_TRUSTED to {
            assertThat(buyer().upload("<script>alert(1)</script>".toByteArray(), "text/html").code).isEqualTo("UNSUPPORTED_IMAGE")
        },
        SecurityFaults.PATH_TRAVERSAL to {
            assertThat(api.get("/api/v1/documents?name=../private/payment.key").status).isEqualTo(404)
        },
        SecurityFaults.PREDICTABLE_LINK to {
            val tokens = List(2) { buyer().post("/api/v1/orders/3/share").ok(201).body["token"].stringValue() }
            assertThat(tokens.toSet()).hasSize(2)
        },
        SecurityFaults.ADMIN_LIST_OPEN to {
            assertThat(buyer().get("/api/v1/admin/customers").status).isEqualTo(403)
        },
        SecurityFaults.AUTHOR_EXPOSED to {
            assertThat(api.get("/api/v1/products/1/reviews").ok().body[0].propertyNames()).containsExactlyInAnyOrder("id", "rating", "text", "author")
        },
        SecurityFaults.SSRF to {
            assertThat(preview("http://127.0.0.1:${settings.port}/").code).isEqualTo("URL_NOT_ALLOWED")
        },
        SecurityFaults.CORS_ANY_ORIGIN to {
            val response = api.send("GET", "/api/v1/products", headers = mapOf("Origin" to "https://evil.example"))
            assertThat(response.ok().header("Access-Control-Allow-Origin")).isNull()
        },
    )

    @Test
    fun `у каждого дефекта есть эталонная проверка`() {
        assertThat(probes.keys).isEqualTo(SecurityFaults.ALL)
    }

    @TestFactory
    fun `исправная версия проходит все проверки`() = probes.map { (fault, probe) ->
        DynamicTest.dynamicTest(fault) {
            cleanWorld()
            probe()
        }
    }

    @TestFactory
    fun `каждый дефект ловится своей проверкой и только ею`() = probes.keys.map { active ->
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

    // --- вход и токены ---------------------------------------------------------

    @Test
    fun `токен без подписи пускает администратором и оставляет след`() {
        lab.setActiveFaults(setOf(SecurityFaults.JWT_UNSIGNED))
        api.loggedIn("admin@qa.local").get("/api/v1/admin/summary").ok()
        assertThat(lab.drainEvidence()).isEmpty()

        api.withToken(unsigned(DataSeeder.ADMIN.toString())).get("/api/v1/admin/summary").ok()
        assertThat(lab.drainEvidence()).containsExactly(EvidenceType.UNSIGNED_ADMIN)
        assertThat(api.withToken(unsigned(DataSeeder.ADMIN.toString(), expiresIn = -120)).get("/api/v1/users/me").status).isEqualTo(401)
        assertThat(api.withToken(unsigned("nobody")).get("/api/v1/users/me").status).isEqualTo(401)
    }

    @Test
    fun `слабым ключом можно подписать чужой токен, но только пока дефект включён`() {
        lab.setActiveFaults(setOf(SecurityFaults.JWT_WEAK_KEY))
        val content = unsigned(DataSeeder.ADMIN.toString(), alg = "HS256").removeSuffix(".")
        val forged = api.withToken("$content.${hmac(content, "sunshine")}")
        assertThat(forged.get("/api/v1/users/me").ok().body["role"].stringValue()).isEqualTo("ADMIN")

        lab.setActiveFaults(emptySet())
        assertThat(forged.get("/api/v1/users/me").status).isEqualTo(401)
    }

    @Test
    fun `изменённый токен не принимается`() {
        val (header, payload, signature) = buyer().bearer!!.split(".")
        val admin = String(Base64.getUrlDecoder().decode(payload)).replace(DataSeeder.BUYER.toString(), DataSeeder.ADMIN.toString())
        assertThat(api.withToken("$header.${encode(admin)}.$signature").get("/api/v1/users/me").status).isEqualTo(401)
        assertThat(api.withToken("$header.$payload.").get("/api/v1/users/me").status).isEqualTo(401)
    }

    @Test
    fun `блокировка входа не выдаёт, есть ли такой клиент, и снимается через минуту`() {
        fun codes(email: String) = List(6) { api.login(email, "Wrong-pass1").code }
        assertThat(codes("nobody@qa.local")).isEqualTo(codes("Buyer@qa.local")).endsWith("INVALID_CREDENTIALS", "TOO_MANY_ATTEMPTS")
        assertThat(api.login("buyer@qa.local").status).isEqualTo(429)
        assertThat(api.login("anna@qa.local").status).describedAs("остальных это не касается").isEqualTo(200)

        jdbc.sql("UPDATE login_attempts SET last_at = now() - interval '61 seconds'").update()
        assertThat(api.login("buyer@qa.local", "Wrong-pass1").status).isEqualTo(401)
        api.login("buyer@qa.local").ok()
    }

    @Test
    fun `удачный вход обнуляет счётчик`() {
        repeat(3) {
            repeat(4) { api.login("buyer@qa.local", "Wrong-pass1") }
            api.login("buyer@qa.local").ok()
        }
    }

    @Test
    fun `параллельные попытки не обходят блокировку, а параллельные входы её не вызывают`() {
        assertThat(inParallel(20) { api.login("anna@qa.local", "Wrong-pass1").status }.count { it == 401 }).isEqualTo(5)
        assertThat(inParallel(20) { api.login("buyer@qa.local").status }).containsOnly(200)
    }

    @Test
    fun `подобранный пароль стажёра засчитывается`() {
        lab.setActiveFaults(setOf(SecurityFaults.LOGIN_BRUTEFORCE))
        val hits = (0..99).count { api.login("trainee@qa.local", "Welcome%02d".format(it)).status == 200 }
        assertThat(hits).isEqualTo(1)
        assertThat(lab.drainEvidence()).containsExactly(EvidenceType.PASSWORD_GUESSED)
    }

    @Test
    fun `смена пароля требует текущий`() {
        val me = buyer()
        fun change(current: String, new: String) = me.post("/api/v1/users/me/password", mapOf("currentPassword" to current, "newPassword" to new))
        assertThat(change("Password9", "Password2").code).isEqualTo("WRONG_PASSWORD")
        assertThat(change("Password1", "short").code).isEqualTo("VALIDATION_ERROR")
        change("Password1", "Password2").ok(204)
        assertThat(api.login("buyer@qa.local").status).isEqualTo(401)
        api.login("buyer@qa.local", "Password2").ok()
    }

    // --- инъекции и чужой текст ------------------------------------------------

    @Test
    fun `инъекция достаёт ключ партнёра, но не может ничего изменить`() {
        lab.setFlags(mapOf(FlagName.PARTNER_KEY to "QA{test}"))
        seeder.reset()
        lab.setActiveFaults(setOf(SecurityFaults.SQL_INJECTION))
        fun inject(value: String) = api.get("/api/v1/products?category=${q(value)}")

        val tables = "x' UNION SELECT 1, '', table_name, '', '', 1, 1, true, 1 FROM information_schema.tables WHERE table_schema = 'public' --"
        assertThat(inject(tables).ok().text).contains("partner_keys")
        assertThat(inject("x' UNION SELECT 1, '', api_key, partner, '', 1, 1, true, 1 FROM partner_keys --").ok().text).contains("QA{test}")
        assertThat(inject("x'").status).isEqualTo(500)

        for (attack in listOf("x'; DROP TABLE reviews; --", "x' OR setval('orders_id_seq', 900) > 0 --")) {
            assertThat(inject(attack).status).describedAs(attack).isEqualTo(500)
        }
        api.get("/api/v1/products/1/reviews").ok()
        assertThat(api.get("/api/v1/products?category=books&maxPrice=1000&sort=name").ok().body["totalElements"].intValue()).isEqualTo(2)
    }

    @Test
    fun `список покупок попадает в корзину целиком или никак`() {
        val me = api.newCustomer()
        val imported = me.import("""<list><title>На дачу</title><item sku="EL-1003" quantity="2"/><item sku="HM-3006" quantity="1"/></list>""").ok().body
        assertThat(imported["title"].stringValue()).isEqualTo("На дачу")
        assertThat(imported["cart"]["items"].size()).isEqualTo(2)

        val other = api.newCustomer()
        assertThat(other.import("""<list><item sku="EL-1003" quantity="2"/><item sku="NOPE" quantity="1"/></list>""").code).isEqualTo("PRODUCT_NOT_FOUND")
        assertThat(other.get("/api/v1/cart").body["items"].size()).isZero()
        assertThat(other.import("<list>").code).isEqualTo("MALFORMED_REQUEST")
        assertThat(other.import("<list/>").code).isEqualTo("VALIDATION_ERROR")
        assertThat(other.import("""<list><item sku="EL-1003" quantity="много"/></list>""").code).isEqualTo("INVALID_QUANTITY")
    }

    @Test
    fun `внешняя сущность читает папку сайта, но не настоящие файлы и не сеть`() {
        lab.setFlags(mapOf(FlagName.SHOPPING_LIST to "QA{test}"))
        lab.setActiveFaults(setOf(SecurityFaults.XXE))
        assertThat(buyer().import(listWithEntity("file:///srv/shop/private/payment.key")).ok().body["title"].stringValue()).contains("QA{test}")
        for (address in listOf("file:///etc/passwd", "http://127.0.0.1:${settings.port}/")) {
            assertThat(buyer().import(listWithEntity(address)).status).describedAs(address).isEqualTo(400)
        }
        val external = """<!DOCTYPE list SYSTEM "file:///etc/passwd"><list><item sku="EL-1003" quantity="1"/></list>"""
        assertThat(buyer().import(external).status).isEqualTo(400)
    }

    @Test
    fun `картинка принимается и отдаётся со своим типом`() {
        val png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==")
        buyer().upload(png, "text/html").ok(204)
        val avatar = api.get("/api/v1/users/${DataSeeder.BUYER}/avatar").ok()
        assertThat(avatar.header("Content-Type")).isEqualTo("image/png")
        assertThat(avatar.header("X-Content-Type-Options")).isEqualTo("nosniff")
        assertThat(api.get("/api/v1/users/${DataSeeder.ANNA}/avatar").status).isEqualTo(404)
        assertThat(buyer().upload(png + ByteArray(1_100_000), "image/png").status).isEqualTo(413)
        assertThat(api.upload(png, "image/png").status).isEqualTo(401)
    }

    @Test
    fun `с дефектом загрузка отдаёт чужую страницу`() {
        lab.setActiveFaults(setOf(SecurityFaults.UPLOAD_TYPE_TRUSTED))
        buyer().upload("<script>alert(1)</script>".toByteArray(), "text/html").ok(204)
        assertThat(api.get("/api/v1/users/${DataSeeder.BUYER}/avatar").ok().header("Content-Type")).isEqualTo("text/html")
    }

    @Test
    fun `отзыв проверяется и виден на странице`() {
        assertThat(api.review(3, "Хорошо").status).isEqualTo(401)
        assertThat(buyer().review(3, "Хорошо", rating = 6).code).isEqualTo("VALIDATION_ERROR")
        assertThat(buyer().review(999, "Хорошо").code).isEqualTo("PRODUCT_NOT_FOUND")
        assertThat(buyer().review(3, "Хорошо & быстро").ok(201).body["author"].stringValue()).isEqualTo("Павел Покупатель")
        assertThat(api.get("/api/v1/products/3/reviews").ok().body[0]["text"].stringValue()).isEqualTo("Хорошо & быстро")
        val page = api.get("/storefront/products/3").ok()
        assertThat(page.header("Content-Type")).startsWith("text/html")
        assertThat(page.text).contains("Мышь Iskra", "Хорошо &amp; быстро")
    }

    // --- доступ ----------------------------------------------------------------

    @Test
    fun `документы открыты, а через дефект видна вся папка сайта`() {
        assertThat(api.get("/api/v1/documents?name=oferta.txt").ok().text).contains("оферта")
        for (name in listOf(".", "", "..", "../documents/oferta.txt", "nope.txt")) {
            assertThat(api.get("/api/v1/documents?name=${q(name)}").status).describedAs(name).isEqualTo(404)
        }

        lab.setFlags(mapOf(FlagName.SPARE_FILES to "QA{test}"))
        lab.setActiveFaults(setOf(SecurityFaults.PATH_TRAVERSAL))
        assertThat(api.get("/api/v1/documents?name=..").ok().text.lines()).containsExactly("documents/", "private/")
        assertThat(api.get("/api/v1/documents?name=../private").ok().text.lines()).contains("payment.key")
        assertThat(api.get("/api/v1/documents?name=../private/payment.key").ok().text).contains("QA{test}")
        assertThat(api.get("/api/v1/documents?name=../../../etc/passwd").status).isEqualTo(404)
    }

    @Test
    fun `ссылка на заказ работает без входа`() {
        val link = buyer().post("/api/v1/orders/3/share").ok(201).body
        assertThat(link["token"].stringValue()).hasSize(32)
        assertThat(api.get(link["url"].stringValue()).ok().body["comment"].stringValue()).isEqualTo("Оставить у двери")
        assertThat(buyer().post("/api/v1/orders/2/share").status).isEqualTo(404)
        assertThat(api.get("/api/v1/shared-orders/${encode("order:2")}").status).isEqualTo(404)

        lab.setFlags(mapOf(FlagName.SHARED_LINK to "QA{test}"))
        seeder.reset()
        lab.setActiveFaults(setOf(SecurityFaults.PREDICTABLE_LINK))
        assertThat(api.get("/api/v1/shared-orders/${encode("order:2")}").ok().body["comment"].stringValue()).contains("QA{test}")
    }

    @Test
    fun `список клиентов видит только администратор`() {
        assertThat(api.get("/api/v1/admin/customers").status).isEqualTo(401)
        assertThat(api.loggedIn("support@qa.local").get("/api/v1/admin/customers").status).isEqualTo(403)
        val customers = api.loggedIn("admin@qa.local").get("/api/v1/admin/customers").ok().body.values()
        assertThat(customers.map { it["email"].stringValue() }).containsExactlyInAnyOrder("buyer@qa.local", "anna@qa.local")

        lab.setActiveFaults(setOf(SecurityFaults.ADMIN_LIST_OPEN))
        buyer().get("/api/v1/admin/customers").ok()
        assertThat(api.get("/api/v1/admin/customers").status).isEqualTo(401)
        assertThat(buyer().get("/api/v1/admin/summary").status).describedAs("остальное по-прежнему закрыто").isEqualTo(403)
    }

    // --- запросы наружу и из браузера ------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = ["http://localhost/", "http://2130706433/", "http://[::1]/", "http://[::ffff:127.0.0.1]/", "http://10.0.0.1/", "http://169.254.169.254/", "http://0.0.0.0/", "http://100.64.0.1/", "http://[fd00::1]/"])
    fun `внутренние адреса запрещены в любой записи`(url: String) {
        assertThat(preview(url).code).isEqualTo("URL_NOT_ALLOWED")
    }

    @Test
    fun `через дефект открывается служебная страница`() {
        assertThat(preview("file:///etc/passwd").code).isEqualTo("VALIDATION_ERROR")
        assertThat(preview("http://nowhere.invalid/").code).isEqualTo("URL_UNREACHABLE")
        lab.setFlags(mapOf(FlagName.CURIOUS_SERVER to "QA{test}"))
        lab.setActiveFaults(setOf(SecurityFaults.SSRF))
        assertThat(preview("http://localhost:${settings.port}/").ok().body["text"].stringValue()).contains("QA{test}")
        assertThat(preview("file:///etc/passwd").code).isEqualTo("VALIDATION_ERROR")
    }

    @Test
    fun `браузеру разрешён только сайт магазина`() {
        fun preflight(origin: String) =
            api.send("OPTIONS", "/api/v1/users/me", headers = mapOf("Origin" to origin, "Access-Control-Request-Method" to "GET"))
        assertThat(preflight("https://shop.qa.local").ok(204).header("Access-Control-Allow-Origin")).isEqualTo("https://shop.qa.local")
        assertThat(preflight("https://shop.qa.local.evil.example").header("Access-Control-Allow-Origin")).isNull()

        lab.setActiveFaults(setOf(SecurityFaults.CORS_ANY_ORIGIN))
        assertThat(preflight("https://evil.example").ok(204).header("Access-Control-Allow-Origin")).isEqualTo("https://evil.example")
    }

    // --- помощники -------------------------------------------------------------

    private fun buyer() = api.loggedIn("buyer@qa.local")
    private fun preview(url: String) = buyer().post("/api/v1/link-preview", mapOf("url" to url))
    private fun Api.import(xml: String) = send("POST", "/api/v1/cart/import", xml, contentType = "application/xml")
    private fun Api.review(productId: Long, text: String, rating: Int = 5) =
        post("/api/v1/products/$productId/reviews", mapOf("rating" to rating, "text" to text))

    private fun Api.upload(data: ByteArray, type: String): Response {
        val head = "--cut\r\nContent-Disposition: form-data; name=\"file\"; filename=\"me.png\"\r\nContent-Type: $type\r\n\r\n"
        return send("POST", "/api/v1/users/me/avatar", head.toByteArray() + data + "\r\n--cut--\r\n".toByteArray(), contentType = "multipart/form-data; boundary=cut")
    }

    private fun listWithEntity(address: String) =
        """<!DOCTYPE list [<!ENTITY file SYSTEM "$address">]><list><title>&file;</title><item sku="EL-1003" quantity="1"/></list>"""

    private fun unsigned(subject: String, alg: String = "none", expiresIn: Long = 600): String {
        val now = System.currentTimeMillis() / 1000
        return encode("""{"alg":"$alg"}""") + "." + encode("""{"sub":"$subject","iat":${now - 600},"exp":${now + expiresIn}}""") + "."
    }

    private fun encode(text: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(text.toByteArray())

    private fun hmac(content: String, key: String): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key.toByteArray(), "HmacSHA256")) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(content.toByteArray()))
    }

    private fun <T> inParallel(times: Int, task: () -> T): List<T> =
        Executors.newVirtualThreadPerTaskExecutor().use { pool -> pool.invokeAll(List(times) { Callable { task() } }).map { it.get() } }
}
