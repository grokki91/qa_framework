package qa.shop.cart

import org.springframework.stereotype.Component
import qa.lab.core.LabBus
import qa.lab.core.ShopFaults
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.OffsetDateTime

data class CartItem(
    val productId: Long,
    val sku: String,
    val name: String,
    val unitPrice: BigDecimal,
    val quantity: Int,
) {
    val lineTotal: BigDecimal get() = unitPrice * quantity.toBigDecimal()
}

data class Coupon(val code: String, val percent: Int, val minTotal: BigDecimal, val validUntil: OffsetDateTime) {
    fun isExpired(): Boolean = validUntil.isBefore(OffsetDateTime.now())
}

data class Totals(val subtotal: BigDecimal, val discount: BigDecimal, val deliveryFee: BigDecimal) {
    val total: BigDecimal = subtotal - discount + deliveryFee
}

/** Единственное место, где считаются деньги: корзина и заказ получают одинаковые суммы. */
@Component
class Pricing(private val lab: LabBus) {

    fun calculate(items: List<CartItem>, coupon: Coupon?): Totals {
        val subtotal = items.fold(ZERO) { sum, item -> sum + item.lineTotal }
        val discount = if (coupon != null && isApplicable(coupon, subtotal)) discount(subtotal, coupon) else ZERO
        return Totals(subtotal, discount, deliveryFee(items, subtotal - discount))
    }

    fun isExpired(coupon: Coupon): Boolean = coupon.isExpired() && !lab.isFaultOn(ShopFaults.EXPIRED_COUPON)

    private fun isApplicable(coupon: Coupon, subtotal: BigDecimal) = !isExpired(coupon) && subtotal >= coupon.minTotal

    private fun discount(subtotal: BigDecimal, coupon: Coupon): BigDecimal {
        val rounding = if (lab.isFaultOn(ShopFaults.DISCOUNT_TRUNCATED)) RoundingMode.DOWN else RoundingMode.HALF_UP
        return (subtotal * coupon.percent.toBigDecimal()).divide(HUNDRED, 2, rounding)
    }

    private fun deliveryFee(items: List<CartItem>, payable: BigDecimal): BigDecimal {
        if (items.isEmpty()) return ZERO
        val free =
            if (lab.isFaultOn(ShopFaults.FREE_DELIVERY_BOUNDARY)) payable > FREE_DELIVERY_FROM
            else payable >= FREE_DELIVERY_FROM
        return if (free) ZERO else DELIVERY_FEE
    }

    private companion object {
        val ZERO: BigDecimal = BigDecimal("0.00")
        val HUNDRED: BigDecimal = BigDecimal(100)
        val DELIVERY_FEE: BigDecimal = BigDecimal("299.00")
        val FREE_DELIVERY_FROM: BigDecimal = BigDecimal("3000.00")
    }
}
