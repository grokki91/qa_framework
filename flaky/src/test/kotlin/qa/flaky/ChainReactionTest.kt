package qa.flaky

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/** Задание «Цепная реакция». Покраснел после обновления JUnit. */
class ChainReactionTest {

    @Test
    @DisplayName("CART: товар попадает в корзину")
    fun step1AddProduct() {
        Shop.addToCart(buyer.token, productId = 18)

        assertThat(cart().path<List<Int>>("items.productId")).containsExactly(18)
    }

    @Test
    @DisplayName("CART: купон применяется")
    fun step2ApplyCoupon() {
        Shop.authorized(buyer.token).body(mapOf("code" to "WELCOME10")).put("/cart/coupon").then().statusCode(200)
    }

    @Test
    @DisplayName("CART-4: скидка 9,999 округляется до 10,00")
    fun step3CheckDiscount() {
        assertThat(cart().path<BigDecimal>("discount")).isEqualByComparingTo("10.00")
    }

    private fun cart() = Shop.authorized(buyer.token).get("/cart").then().statusCode(200).extract()

    companion object {
        private val buyer = Shop.newCustomer()
    }
}
