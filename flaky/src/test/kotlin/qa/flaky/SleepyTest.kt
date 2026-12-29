package qa.flaky

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/** Задание «Соня». На CI падает несколько раз в день. */
class SleepyTest {

    @Test
    @DisplayName("NTF-1, EVT-4: в письме о заказе указана полная сумма вместе с доставкой")
    fun letterContainsTotal() {
        val buyer = Shop.newCustomer()
        Shop.addToCart(buyer.token, productId = 14)
        val order = Shop.authorized(buyer.token).body(mapOf("address" to "Москва")).post("/orders").then().statusCode(201).extract()

        // Письму нужно время, чтобы дойти
        Thread.sleep(1500)

        val letters = Shop.delivery().queryParam("recipient", buyer.email).get("/notifications")
            .then().statusCode(200).extract().path<List<String>>("text")
        assertThat(letters).hasSize(1)
        assertThat(letters.single()).contains("${order.path<Any>("total")}")
    }
}
