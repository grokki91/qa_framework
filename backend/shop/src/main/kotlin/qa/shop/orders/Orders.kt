package qa.shop.orders

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import qa.lab.core.list
import qa.lab.core.one
import qa.lab.core.oneOrNull
import qa.shop.cart.CartItem
import qa.shop.cart.Totals
import qa.shop.common.PageResponse
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID

enum class OrderStatus {
    NEW, PAID, ASSEMBLING, SHIPPED, DELIVERED, CANCELLED;

    /** Следующий шаг, который может сделать сотрудник. NEW → PAID происходит только при оплате. */
    fun nextByStaff(): OrderStatus? = when (this) {
        PAID -> ASSEMBLING
        ASSEMBLING -> SHIPPED
        SHIPPED -> DELIVERED
        else -> null
    }
}

data class Order(
    val id: Long,
    val userId: UUID,
    val status: OrderStatus,
    val address: String,
    val comment: String?,
    val couponCode: String?,
    val subtotal: BigDecimal,
    val discount: BigDecimal,
    val deliveryFee: BigDecimal,
    val total: BigDecimal,
    val createdAt: OffsetDateTime,
)

data class OrderItem(val productId: Long, val name: String, val unitPrice: BigDecimal, val quantity: Int) {
    val lineTotal: BigDecimal get() = unitPrice * quantity.toBigDecimal()
}

data class IdempotencyRecord(val orderId: Long, val requestHash: String, val createdAt: OffsetDateTime)

@Repository
class OrderRepository(private val jdbc: JdbcClient) {

    fun insert(userId: UUID, address: String, comment: String?, couponCode: String?, totals: Totals, items: List<CartItem>): Long {
        val orderId = jdbc.sql(
            """
            INSERT INTO orders (user_id, address, comment, coupon_code, subtotal, discount, delivery_fee, total)
            VALUES (:userId, :address, :comment, :coupon, :subtotal, :discount, :deliveryFee, :total)
            RETURNING id
            """
        )
            .param("userId", userId).param("address", address).param("comment", comment).param("coupon", couponCode)
            .param("subtotal", totals.subtotal).param("discount", totals.discount)
            .param("deliveryFee", totals.deliveryFee).param("total", totals.total)
            .one<Long>()

        items.forEach {
            jdbc.sql(
                """
                INSERT INTO order_items (order_id, product_id, name, unit_price, quantity)
                VALUES (:orderId, :productId, :name, :unitPrice, :quantity)
                """
            )
                .param("orderId", orderId).param("productId", it.productId).param("name", it.name)
                .param("unitPrice", it.unitPrice).param("quantity", it.quantity)
                .update()
        }
        return orderId
    }

    fun find(id: Long): Order? = select(id, "")

    fun findForUpdate(id: Long): Order? = select(id, "FOR UPDATE")

    private fun select(id: Long, suffix: String): Order? =
        jdbc.sql("SELECT * FROM orders WHERE id = :id $suffix").param("id", id)
            .oneOrNull<Order>()

    fun items(orderId: Long): List<OrderItem> =
        jdbc.sql("SELECT product_id, name, unit_price, quantity FROM order_items WHERE order_id = :id ORDER BY product_id")
            .param("id", orderId).list<OrderItem>()

    /** Позиции заказа с сегодняшними ценами вместо цен на момент покупки. */
    fun itemsAtCurrentPrices(orderId: Long): List<OrderItem> =
        jdbc.sql(
            """
            SELECT oi.product_id, oi.name, p.price AS unit_price, oi.quantity
              FROM order_items oi JOIN products p ON p.id = oi.product_id
             WHERE oi.order_id = :id ORDER BY oi.product_id
            """
        ).param("id", orderId).list<OrderItem>()

    /** @param userId null — заказы всех покупателей */
    fun search(userId: UUID?, status: OrderStatus?, page: Int, size: Int): PageResponse<Order> {
        val params = buildMap {
            if (userId != null) put("userId", userId)
            if (status != null) put("status", status.name)
        }
        val where = listOfNotNull("TRUE", userId?.let { "user_id = :userId" }, status?.let { "status = :status" }).joinToString(" AND ")
        val total = jdbc.sql("SELECT count(*) FROM orders WHERE $where").params(params).one<Long>()
        val content = jdbc.sql("SELECT * FROM orders WHERE $where ORDER BY id DESC LIMIT :limit OFFSET :offset")
            .params(params).param("limit", size).param("offset", page.toLong() * size)
            .list<Order>()
        return PageResponse.of(content, page, size, total)
    }

    fun placedRecently(userId: UUID): Boolean =
        jdbc.sql("SELECT count(*) FROM orders WHERE user_id = :id AND created_at > now() - interval '5 seconds'").param("id", userId).one<Long>() > 0

    fun setStatus(id: Long, status: OrderStatus) {
        jdbc.sql("UPDATE orders SET status = :status WHERE id = :id").param("status", status.name).param("id", id).update()
    }

    fun findIdempotencyRecord(userId: UUID, key: String): IdempotencyRecord? =
        jdbc.sql(
            """
            SELECT order_id, request_hash, created_at FROM idempotency_keys
             WHERE user_id = :userId AND idempotency_key = :key AND created_at > now() - interval '24 hours'
            """
        ).param("userId", userId).param("key", key).oneOrNull<IdempotencyRecord>()

    fun saveIdempotencyKey(userId: UUID, key: String, requestHash: String, orderId: Long) {
        jdbc.sql(
            """
            INSERT INTO idempotency_keys (user_id, idempotency_key, request_hash, order_id)
            VALUES (:userId, :key, :hash, :orderId)
            ON CONFLICT (user_id, idempotency_key) DO UPDATE
               SET request_hash = excluded.request_hash, order_id = excluded.order_id, created_at = now()
            """
        ).param("userId", userId).param("key", key).param("hash", requestHash).param("orderId", orderId).update()
    }
}

@Repository
class StockRepository(private val jdbc: JdbcClient) {

    /** Проверка и списание одним запросом: параллельный заказ не проскочит между ними. */
    fun take(productId: Long, quantity: Int): Boolean =
        jdbc.sql("UPDATE products SET stock = stock - :quantity WHERE id = :id AND stock >= :quantity")
            .param("quantity", quantity).param("id", productId).update() == 1

    fun current(productId: Long): Int =
        jdbc.sql("SELECT stock FROM products WHERE id = :id").param("id", productId).one<Int>()

    fun takeUnchecked(productId: Long, quantity: Int) = change(productId, -quantity)

    fun putBack(productId: Long, quantity: Int) = change(productId, quantity)

    private fun change(productId: Long, delta: Int) {
        jdbc.sql("UPDATE products SET stock = stock + :delta WHERE id = :id").param("delta", delta).param("id", productId).update()
    }
}
