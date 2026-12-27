package qa.shop.cart

import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.stereotype.Repository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import qa.lab.core.LabBus
import qa.lab.core.ShopFaults
import qa.lab.core.list
import qa.lab.core.one
import qa.lab.core.oneOrNull
import qa.shop.catalog.ProductRepository
import qa.shop.catalog.productNotFound
import qa.shop.common.badRequest
import qa.shop.common.conflict
import qa.shop.common.notFound
import qa.shop.common.unprocessable
import qa.shop.config.Secured
import qa.shop.users.User
import java.math.BigDecimal
import java.util.UUID

data class CartItemResponse(
    val productId: Long,
    val sku: String,
    val name: String,
    val unitPrice: BigDecimal,
    val quantity: Int,
    val lineTotal: BigDecimal,
)

data class CartResponse(
    val items: List<CartItemResponse>,
    val couponCode: String?,
    val subtotal: BigDecimal,
    val discount: BigDecimal,
    val deliveryFee: BigDecimal,
    val total: BigDecimal,
)

data class AddItemRequest(
    @field:NotNull(message = "Укажите productId") val productId: Long?,
    @field:NotNull(message = "Укажите quantity") val quantity: Int?,
)

data class ChangeQuantityRequest(@field:NotNull(message = "Укажите quantity") val quantity: Int?)

data class CouponRequest(@field:NotBlank(message = "Укажите код купона") val code: String?)

@Repository
class CartRepository(private val jdbc: JdbcClient) {

    /** Блокировка корзины выстраивает параллельные действия одного покупателя в очередь. */
    fun lock(userId: UUID) {
        jdbc.sql("INSERT INTO carts (user_id) VALUES (:id) ON CONFLICT DO NOTHING").param("id", userId).update()
        jdbc.sql("SELECT user_id FROM carts WHERE user_id = :id FOR UPDATE").param("id", userId).one<UUID>()
    }

    fun items(userId: UUID): List<CartItem> =
        jdbc.sql(
            """
            SELECT ci.product_id, p.sku, p.name, p.price AS unit_price, ci.quantity
              FROM cart_items ci JOIN products p ON p.id = ci.product_id
             WHERE ci.user_id = :id AND p.active
             ORDER BY ci.product_id
            """
        ).param("id", userId).list<CartItem>()

    fun coupon(userId: UUID): Coupon? =
        jdbc.sql(
            """
            SELECT c.code, c.percent, c.min_total, c.valid_until
              FROM carts JOIN coupons c ON c.code = carts.coupon_code
             WHERE carts.user_id = :id
            """
        ).param("id", userId).oneOrNull<Coupon>()

    fun findCoupon(code: String): Coupon? =
        jdbc.sql("SELECT code, percent, min_total, valid_until FROM coupons WHERE code = :code")
            .param("code", code).oneOrNull<Coupon>()

    fun setCoupon(userId: UUID, code: String?) {
        jdbc.sql("UPDATE carts SET coupon_code = :code WHERE user_id = :id").param("code", code).param("id", userId).update()
    }

    fun putItem(userId: UUID, productId: Long, quantity: Int) {
        jdbc.sql(
            """
            INSERT INTO cart_items (user_id, product_id, quantity) VALUES (:userId, :productId, :quantity)
            ON CONFLICT (user_id, product_id) DO UPDATE SET quantity = excluded.quantity
            """
        ).param("userId", userId).param("productId", productId).param("quantity", quantity).update()
    }

    fun removeItem(userId: UUID, productId: Long): Boolean =
        jdbc.sql("DELETE FROM cart_items WHERE user_id = :userId AND product_id = :productId")
            .param("userId", userId).param("productId", productId).update() == 1

    fun clear(userId: UUID) {
        jdbc.sql("DELETE FROM cart_items WHERE user_id = :id").param("id", userId).update()
        setCoupon(userId, null)
    }
}

@Service
class CartService(
    private val carts: CartRepository,
    private val products: ProductRepository,
    private val pricing: Pricing,
    private val lab: LabBus,
) {
    @Transactional(readOnly = true)
    fun view(userId: UUID): CartResponse {
        val items = carts.items(userId)
        val coupon = carts.coupon(userId)
        val totals = pricing.calculate(items, coupon)
        return CartResponse(
            items.map { CartItemResponse(it.productId, it.sku, it.name, it.unitPrice, it.quantity, it.lineTotal) },
            coupon?.code, totals.subtotal, totals.discount, totals.deliveryFee, totals.total,
        )
    }

    @Transactional
    fun add(userId: UUID, productId: Long, quantity: Int): CartResponse {
        requireQuantity(quantity)
        carts.lock(userId)
        val alreadyInCart = carts.items(userId).find { it.productId == productId }?.quantity ?: 0
        val newQuantity = alreadyInCart + quantity
        requireQuantity(newQuantity)
        requireStock(productId, newQuantity)
        carts.putItem(userId, productId, newQuantity)
        return view(userId)
    }

    /** Весь список или ничего: ошибка в одной строке отменяет остальные. */
    @Transactional
    fun addAll(userId: UUID, items: List<Pair<String, Int>>): CartResponse {
        for ((sku, quantity) in items) {
            val product = products.findActiveBySku(sku) ?: throw notFound("PRODUCT_NOT_FOUND", "Товар с артикулом $sku не найден")
            add(userId, product.id, quantity)
        }
        return view(userId)
    }

    @Transactional
    fun changeQuantity(userId: UUID, productId: Long, quantity: Int): CartResponse {
        // Дефект: проверка есть при добавлении, но забыта при изменении
        if (!lab.isFaultOn(ShopFaults.PATCH_QUANTITY)) requireQuantity(quantity)
        carts.lock(userId)
        if (carts.items(userId).none { it.productId == productId }) throw itemNotFound(productId)
        requireStock(productId, quantity)
        carts.putItem(userId, productId, quantity)
        return view(userId)
    }

    @Transactional
    fun remove(userId: UUID, productId: Long): CartResponse {
        carts.lock(userId)
        if (!carts.removeItem(userId, productId)) throw itemNotFound(productId)
        return view(userId)
    }

    @Transactional
    fun applyCoupon(userId: UUID, code: String): CartResponse {
        carts.lock(userId)
        val coupon = carts.findCoupon(code) ?: throw notFound("COUPON_NOT_FOUND", "Купон $code не найден")
        if (pricing.isExpired(coupon)) throw unprocessable("COUPON_EXPIRED", "Срок действия купона истёк")
        if (view(userId).subtotal < coupon.minTotal) {
            throw unprocessable("COUPON_MIN_TOTAL", "Купон действует при сумме товаров от ${coupon.minTotal}")
        }
        carts.setCoupon(userId, coupon.code)
        return view(userId)
    }

    @Transactional
    fun removeCoupon(userId: UUID): CartResponse {
        carts.lock(userId)
        carts.setCoupon(userId, null)
        return view(userId)
    }

    private fun requireQuantity(quantity: Int) {
        if (quantity !in 1..MAX_QUANTITY) {
            throw badRequest("INVALID_QUANTITY", "Количество одного товара — от 1 до $MAX_QUANTITY")
        }
    }

    private fun requireStock(productId: Long, quantity: Int) {
        val product = products.findActive(productId) ?: throw productNotFound(productId)
        if (product.stock < quantity) throw insufficientStock(product.name)
    }

    private fun itemNotFound(productId: Long) = notFound("CART_ITEM_NOT_FOUND", "Товара $productId нет в корзине")

    private companion object {
        const val MAX_QUANTITY = 99
    }
}

fun insufficientStock(name: String) = conflict("INSUFFICIENT_STOCK", "Товара «$name» не хватает на складе")

@RestController
@RequestMapping("/api/v1/cart")
@Tag(name = "Корзина")
@Secured
class CartController(private val service: CartService) {

    @GetMapping
    fun view(@AuthenticationPrincipal user: User) = service.view(user.id)

    @PostMapping("/items")
    fun add(@AuthenticationPrincipal user: User, @Valid @RequestBody request: AddItemRequest) =
        service.add(user.id, request.productId!!, request.quantity!!)

    @PatchMapping("/items/{productId}")
    fun changeQuantity(
        @AuthenticationPrincipal user: User,
        @PathVariable productId: Long,
        @Valid @RequestBody request: ChangeQuantityRequest,
    ) = service.changeQuantity(user.id, productId, request.quantity!!)

    @DeleteMapping("/items/{productId}")
    fun remove(@AuthenticationPrincipal user: User, @PathVariable productId: Long) = service.remove(user.id, productId)

    @PutMapping("/coupon")
    fun applyCoupon(@AuthenticationPrincipal user: User, @Valid @RequestBody request: CouponRequest) =
        service.applyCoupon(user.id, request.code!!)

    @DeleteMapping("/coupon")
    fun removeCoupon(@AuthenticationPrincipal user: User) = service.removeCoupon(user.id)
}
