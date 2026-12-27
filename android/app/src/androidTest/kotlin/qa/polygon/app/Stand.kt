package qa.polygon.app

import android.os.ParcelFileDescriptor
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Магазин напрямую через REST: подготовить данные и сверить результат, не трогая экран. */
class Buyer private constructor(val email: String, private val token: String) {

    fun addToCart(productId: Int, quantity: Int = 1) {
        call("POST", "/cart/items", """{"productId": $productId, "quantity": $quantity}""", token)
    }

    fun orderCount(): Int = JSONObject(call("GET", "/orders", token = token)).getInt("totalElements")

    companion object {
        const val PASSWORD = "Password1"

        fun existing(email: String) = Buyer(email, login(email))

        /** Новый покупатель с пустой корзиной. Так тесты не мешают друг другу. */
        fun new(): Buyer {
            val email = "app-${UUID.randomUUID()}@qa.local"
            call("POST", "/auth/register", """{"email": "$email", "password": "$PASSWORD", "name": "Автотест"}""")
            return existing(email)
        }

        private fun login(email: String): String =
            JSONObject(call("POST", "/auth/login", """{"email": "$email", "password": "$PASSWORD"}""")).getString("accessToken")
    }
}

/** Запрос к REST API магазина. Возвращает тело ответа, на отказ бросает исключение. */
fun call(method: String, path: String, body: String? = null, token: String? = null): String {
    val connection = URL("${BuildConfig.SHOP_URL}/api/v1$path").openConnection() as HttpURLConnection
    connection.requestMethod = method
    connection.connectTimeout = 5000
    connection.readTimeout = 5000
    token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
    if (body != null) {
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.outputStream.use { it.write(body.toByteArray()) }
    }
    check(connection.responseCode < 400) { "$method $path: ${connection.responseCode} ${connection.errorStream?.reader()?.readText()}" }
    return connection.inputStream.use { it.reader().readText() }
}

/** Действия с приложением и телефоном. */
object Phone {

    private val app: PolygonApp = ApplicationProvider.getApplicationContext()

    /** Состояние, как после установки. */
    fun reset() {
        app.storage.clearSession()
        app.storage.catalog = null
        app.storage.orders = null
    }

    fun login(buyer: Buyer) {
        ActivityScenario.launch(LoginActivity::class.java)
        onView(withId(R.id.email)).perform(replaceText(buyer.email))
        onView(withId(R.id.password)).perform(replaceText(Buyer.PASSWORD), closeSoftKeyboard())
        onView(withId(R.id.sign_in)).perform(click())
        eventually { check(app.storage.accessToken != null) { "Вход не удался" } }
    }

    fun logout() = app.logout()

    /** Выполняет действия без связи и обязательно возвращает её. */
    fun offline(actions: () -> Unit) {
        try {
            shell("svc wifi disable")
            shell("svc data disable")
            eventually { check(!shopAnswers()) { "Связь ещё есть" } }
            actions()
        } finally {
            shell("svc wifi enable")
            shell("svc data enable")
            eventually(timeoutMs = 30_000) { check(shopAnswers()) { "Связь не вернулась" } }
        }
    }

    private fun shopAnswers() = runCatching { call("GET", "/categories") }.isSuccess

    fun shell(command: String): String {
        val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(output).use { it.reader().readText() }
    }
}

/** Повторяет проверку, пока она не пройдёт: экран загружает данные не мгновенно. */
fun eventually(timeoutMs: Long = 5_000, check: () -> Unit) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (true) {
        try {
            return check()
        } catch (e: Throwable) {
            if (System.currentTimeMillis() > deadline) throw e
            Thread.sleep(100)
        }
    }
}
