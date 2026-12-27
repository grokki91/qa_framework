package qa.polygon.app

import android.content.Intent
import android.view.View
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import org.hamcrest.Matchers.containsString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.time.Duration

/** Осторожно, спойлеры: эталонная проверка каждого дефекта приложения. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "ru-w400dp-h800dp")
class AppTest {

    private val app: PolygonApp = ApplicationProvider.getApplicationContext()
    private lateinit var shop: FakeShop
    private val opened = mutableListOf<ActivityScenario<*>>()

    @Before
    fun openShop() = newWorld(emptySet())

    @After
    fun close() {
        // Экран, который закрылся сам, закрывать нельзя: ActivityScenario будет ждать его 45 секунд
        ShadowLooper.idleMainLooper()
        opened.filter { it.state != Lifecycle.State.DESTROYED }.forEach { it.close() }
        opened.clear()
        shop.close()
    }

    private fun newWorld(faults: Set<Fault>) {
        if (::shop.isInitialized) close()
        app.storage.clearSession()
        app.storage.catalog = null
        app.storage.orders = null
        app.storage.faults = emptySet()
        shop = FakeShop().also { it.faults = faults }
        app.api.baseUrl = shop.url
    }

    private val probes: Map<Fault, () -> Unit> = mapOf(
        Fault.LAST_PAGE_LOST to {
            val catalog = open(CatalogActivity::class.java)
            eventually { assertEquals(20, catalog.rows()) }
            catalog.scrollDown()
            eventually { assertEquals(FakeShop.PRODUCTS, catalog.rows()) }
        },
        Fault.OFFLINE_BLANK to {
            val online = open(CatalogActivity::class.java)
            eventually { assertEquals(20, online.rows()) }
            opened.remove(online)
            online.close()
            app.api.baseUrl = NOWHERE
            val offline = open(CatalogActivity::class.java)
            eventually { onView(withId(R.id.message)).check(matches(isDisplayed())) }
            assertEquals(20, offline.rows())
        },
        Fault.RETRY_DEAD to {
            app.api.baseUrl = NOWHERE
            val catalog = open(CatalogActivity::class.java)
            eventually { onView(withId(R.id.retry)).check(matches(isDisplayed())) }
            app.api.baseUrl = shop.url
            onView(withId(R.id.retry)).perform(click())
            eventually { assertEquals(20, catalog.rows()) }
        },
        Fault.LINK_IGNORED to {
            val product = openLink(3)
            eventually { onView(withId(R.id.name)).check(matches(withText("Товар 3"))) }
            product.onActivity { it.startActivity(link(5).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
            // Robolectric не доставляет ссылку сам, как это делает Android
            product.onActivity { activity -> shadowOf(activity).nextStartedActivity?.let { deliver(activity, it) } }
            eventually { onView(withId(R.id.name)).check(matches(withText("Товар 5"))) }
            product.recreate()
            eventually { onView(withId(R.id.name)).check(matches(withText("Товар 5"))) }
        },
        Fault.INPUT_LOST to {
            val cart = openFilledCart()
            onView(withId(R.id.address)).perform(replaceText("Тверь, 1"))
            cart.recreate()
            eventually { onView(withId(R.id.address)).check(matches(isDisplayed())) }
            onView(withId(R.id.address)).check(matches(withText("Тверь, 1")))
        },
        Fault.DOUBLE_TAP to {
            val cart = openFilledCart()
            onView(withId(R.id.address)).perform(replaceText("Тверь, 1"))
            cart.onActivity { activity -> repeat(2) { activity.findViewById<View>(R.id.place_order).performClick() } }
            eventually { cart.onActivity { assertTrue(it.isFinishing || it.isDestroyed) } }
            assertEquals(3, shop.orderCount)
        },
        Fault.KOPECKS_HIDDEN to {
            openLink(3)
            eventually { onView(withId(R.id.price)).check(matches(withText("499,50 ₽"))) }
        },
        Fault.PREVIOUS_USER to {
            login("anna")
            open(OrdersActivity::class.java)
            eventually { onView(withText(containsString("№ 2"))).check(matches(isDisplayed())) }
            app.logout()
            login("buyer")
            open(OrdersActivity::class.java)
            eventually { onView(withText(containsString("№ 3"))).check(matches(isDisplayed())) }
        },
    )

    @Test
    fun `у каждого дефекта есть эталонная проверка`() = assertEquals(Fault.entries.toSet(), probes.keys)

    @Test
    fun `дефекты приложения и стенда называются одинаково`() {
        val source = File("../../backend/lab-core/src/main/kotlin/qa/lab/core/AppFaults.kt").readText()
        assertEquals(Regex("\"(app\\.[a-z-]+)\"").findAll(source).map { it.groupValues[1] }.toSet(), Fault.entries.map { it.id }.toSet())
    }

    @Test
    fun `исправная версия проходит все проверки`() = probes.forEach { (fault, probe) ->
        newWorld(emptySet())
        explain("Исправная версия не прошла проверку $fault", probe)
    }

    @Test
    fun `каждый дефект ловится своей проверкой`() = probes.forEach { (fault, probe) ->
        newWorld(setOf(fault))
        assertThrows("Дефект $fault не пойман", Throwable::class.java) { probe() }
    }

    @Test
    fun `дефект не ломает чужие проверки`() = Fault.entries.forEach { active ->
        probes.filterKeys { it != active }.forEach { (other, probe) ->
            newWorld(setOf(active))
            explain("Дефект $active сломал чужую проверку $other", probe)
        }
    }

    @Test
    fun `истёкший токен обновляется незаметно`() {
        login("buyer")
        shop.expired = "buyer-1"
        open(OrdersActivity::class.java)
        eventually { onView(withText(containsString("№ 3"))).check(matches(isDisplayed())) }
        assertEquals("buyer-2", app.storage.accessToken)
    }

    @Test
    fun `неверный пароль объясняется`() {
        open(LoginActivity::class.java)
        onView(withId(R.id.email)).perform(replaceText("buyer@qa.local"))
        onView(withId(R.id.password)).perform(replaceText("nope"))
        onView(withId(R.id.sign_in)).perform(click())
        eventually { onView(withId(R.id.message)).check(matches(withText("Неверный email или пароль"))) }
    }

    // --- помощники -------------------------------------------------------------

    private fun <T : android.app.Activity> open(type: Class<T>): ActivityScenario<T> = ActivityScenario.launch(type).also { opened += it }
    private fun link(id: Int) = Intent(Intent.ACTION_VIEW, "qapolygon://product/$id".toUri()).setPackage(app.packageName)
    private fun openLink(id: Int): ActivityScenario<ProductActivity> = ActivityScenario.launch<ProductActivity>(link(id)).also { opened += it }

    private fun deliver(activity: ProductActivity, intent: Intent) {
        android.app.Activity::class.java.getDeclaredMethod("onNewIntent", Intent::class.java).apply { isAccessible = true }.invoke(activity, intent)
    }

    private fun login(user: String) = app.storage.saveSession("$user-1", "$user-refresh")

    private fun openFilledCart(): ActivityScenario<CartActivity> {
        login("buyer")
        val product = openLink(1)
        eventually { onView(withId(R.id.add)).check(matches(isDisplayed())) }
        onView(withId(R.id.add)).perform(click())
        eventually { product.onActivity { assertTrue(it.findViewById<View>(R.id.add).isEnabled) } }
        return open(CartActivity::class.java).also { eventually { onView(withId(R.id.address)).check(matches(isDisplayed())) } }
    }

    private fun ActivityScenario<CatalogActivity>.rows(): Int {
        var count = 0
        onActivity { count = it.findViewById<RecyclerView>(R.id.list).adapter!!.itemCount }
        return count
    }

    private fun ActivityScenario<CatalogActivity>.scrollDown() = onActivity { it.findViewById<RecyclerView>(R.id.list).scrollBy(0, 100_000) }

    private fun eventually(check: () -> Unit) {
        val deadline = System.nanoTime() + WAIT.toNanos()
        while (true) {
            ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS)
            try {
                return check()
            } catch (e: Throwable) {
                if (System.nanoTime() > deadline) throw e
                Thread.sleep(20)
            }
        }
    }

    private fun explain(message: String, probe: () -> Unit) = try {
        probe()
    } catch (e: Throwable) {
        throw AssertionError(message, e)
    }

    private companion object {
        val WAIT: Duration = Duration.ofSeconds(2)

        /** Порт, который никто не слушает: для приложения это обрыв связи. */
        const val NOWHERE = "http://127.0.0.1:1"
    }
}
