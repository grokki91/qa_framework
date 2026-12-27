package qa.shop.billing

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import qa.lab.core.one
import qa.lab.core.oneOrNull
import java.math.BigDecimal

data class Refund(val id: Long, val orderId: Long, val amount: BigDecimal)

/** Возвраты денег: и по запросу бухгалтерии, и автоматические при отмене. */
@Repository
class Refunds(private val jdbc: JdbcClient) {

    fun findByRequest(requestId: String): Refund? =
        jdbc.sql("SELECT id, order_id, amount FROM refunds WHERE request_id = :id ORDER BY id LIMIT 1")
            .param("id", requestId).oneOrNull<Refund>()

    fun total(orderId: Long): BigDecimal =
        jdbc.sql("SELECT coalesce(sum(amount), 0.00) FROM refunds WHERE order_id = :id").param("id", orderId).one<BigDecimal>()

    fun add(requestId: String, orderId: Long, amount: BigDecimal, reason: String?): Refund {
        val id = jdbc.sql("INSERT INTO refunds (request_id, order_id, amount, reason) VALUES (:request, :order, :amount, :reason) RETURNING id")
            .param("request", requestId).param("order", orderId).param("amount", amount).param("reason", reason)
            .one<Long>()
        return Refund(id, orderId, amount)
    }
}
