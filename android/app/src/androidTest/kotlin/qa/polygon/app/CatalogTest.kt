package qa.polygon.app

import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Пример. Запускается на эмуляторе или телефоне и работает с настоящим стендом. */
@RunWith(AndroidJUnit4::class)
class CatalogTest {

    @Before
    fun cleanPhone() = Phone.reset()

    @Test
    fun catalogShowsProducts() {
        ActivityScenario.launch(CatalogActivity::class.java)

        eventually { onView(withText("Наушники Volna")).check(matches(isDisplayed())) }
    }

    // Что ещё проверить: конец списка (APP-1), работу без связи (APP-2), повтор (APP-3), суммы (APP-4),
    // ссылки (APP-5), поворот (APP-6), двойное нажатие (APP-7), смену пользователя (APP-8)
}
