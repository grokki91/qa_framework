package qa.polygon

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import qa.polygon.support.Shop
import java.math.BigDecimal

@DisplayName("Корзина")
class CartTest {

    /**
     * Тест зелёный и выглядит полезным, но на круглых суммах многие дефекты расчёта не видны.
     * Подумайте, какие цены и количества его усилят.
     */
    @Test
    @DisplayName("CART-8: итог складывается из товаров, скидки и доставки")
    fun totalIsCalculated() {
        val buyer = Shop.newCustomerToken()

        Shop.authorized(buyer).body(mapOf("productId" to WATER_BOTTLE, "quantity" to 2)).post("/cart/items")
            .then().statusCode(200)
        val cart = Shop.authorized(buyer).body(mapOf("code" to "WELCOME10")).put("/cart/coupon")
            .then().statusCode(200).extract().jsonPath()

        assertThat(cart.getObject("subtotal", BigDecimal::class.java)).isEqualByComparingTo("1580.00")
        assertThat(cart.getObject("discount", BigDecimal::class.java)).isEqualByComparingTo("158.00")
        assertThat(cart.getObject("deliveryFee", BigDecimal::class.java)).isEqualByComparingTo("299.00")
        assertThat(cart.getObject("total", BigDecimal::class.java)).isEqualByComparingTo("1721.00")
    }

    private companion object {
        const val WATER_BOTTLE = 22
    }

    // Что ещё проверить: границы количества (CART-2), купоны (CART-5, CART-6), порог доставки (CART-7).
    // Заказам отдельный класс: OrderTest
}
