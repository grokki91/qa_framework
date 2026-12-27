package qa.polygon.app

import android.content.Intent
import android.net.Uri
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.hamcrest.Matchers.startsWith
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Осторожно, спойлеры: по одному тесту на каждый дефект приложения. */
@RunWith(AndroidJUnit4::class)
class Solutions {

    @Before
    fun cleanPhone() = Phone.reset()

    @Test
    fun wholeCatalog() {
        val catalog = openCatalog()
        catalog.onActivity { it.findViewById<RecyclerView>(R.id.list).scrollBy(0, 100_000) }
        eventually { assertEquals(24, catalog.rows()) }
    }

    @Test
    fun offlineCatalog() {
        openCatalog().close()
        Phone.offline {
            val catalog = ActivityScenario.launch(CatalogActivity::class.java)
            eventually(15_000) { onView(withId(R.id.message)).check(matches(isDisplayed())) }
            assertEquals(20, catalog.rows())
        }
    }

    @Test
    fun retry() {
        lateinit var catalog: ActivityScenario<CatalogActivity>
        Phone.offline {
            catalog = ActivityScenario.launch(CatalogActivity::class.java)
            eventually(15_000) { onView(withId(R.id.retry)).check(matches(isDisplayed())) }
        }
        onView(withId(R.id.retry)).perform(click())
        eventually { assertEquals(20, catalog.rows()) }
    }

    @Test
    fun kopecks() {
        ActivityScenario.launch<ProductActivity>(link(5))
        eventually { onView(withId(R.id.price)).check(matches(withText("499,50 ₽"))) }
    }

    @Test
    fun secondLink() {
        val product = ActivityScenario.launch<ProductActivity>(link(3))
        eventually { onView(withId(R.id.name)).check(matches(withText("Мышь Iskra"))) }
        product.onActivity { it.startActivity(link(5)) }
        eventually { onView(withId(R.id.name)).check(matches(withText("Кабель USB-C"))) }
    }

    @Test
    fun rotation() {
        val cart = openFilledCart(Buyer.new())
        onView(withId(R.id.address)).perform(replaceText("Тверь, 1"))
        cart.recreate()
        eventually { onView(withId(R.id.address)).check(matches(isDisplayed())) }
        onView(withId(R.id.address)).check(matches(withText("Тверь, 1")))
    }

    @Test
    fun doubleTap() {
        val buyer = Buyer.new()
        val cart = openFilledCart(buyer)
        onView(withId(R.id.address)).perform(replaceText("Тверь, 1"))
        cart.onActivity { activity -> repeat(2) { activity.findViewById<View>(R.id.place_order).performClick() } }
        eventually { onView(withText("Статус: NEW")).check(matches(isDisplayed())) }
        assertEquals(1, buyer.orderCount())
    }

    @Test
    fun nextUser() {
        Phone.login(Buyer.existing("anna@qa.local"))
        ActivityScenario.launch(OrdersActivity::class.java).use {
            eventually { onView(withText(startsWith("№ 2,"))).check(matches(isDisplayed())) }
        }
        Phone.logout()
        Phone.login(Buyer.existing("buyer@qa.local"))
        ActivityScenario.launch(OrdersActivity::class.java)
        eventually { onView(withText(startsWith("№ 3,"))).check(matches(isDisplayed())) }
        onView(withText(startsWith("№ 2,"))).check(doesNotExist())
    }

    private fun openCatalog(): ActivityScenario<CatalogActivity> =
        ActivityScenario.launch(CatalogActivity::class.java).also { catalog -> eventually { assertEquals(20, catalog.rows()) } }

    private fun openFilledCart(buyer: Buyer): ActivityScenario<CartActivity> {
        buyer.addToCart(3)
        Phone.login(buyer)
        return ActivityScenario.launch(CartActivity::class.java)
            .also { eventually { onView(withId(R.id.address)).check(matches(isDisplayed())) } }
    }

    private fun link(id: Int) = Intent(Intent.ACTION_VIEW, Uri.parse("qapolygon://product/$id")).setPackage("qa.polygon.app")

    private fun ActivityScenario<CatalogActivity>.rows(): Int {
        var count = 0
        onActivity { count = it.findViewById<RecyclerView>(R.id.list).adapter!!.itemCount }
        return count
    }
}
