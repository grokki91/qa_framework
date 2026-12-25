package qa.shop.billing

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import qa.lab.core.EvidenceType
import qa.lab.core.LabBus
import qa.lab.core.ProtocolFaults
import qa.lab.core.list
import qa.lab.core.one
import qa.lab.core.oneOrNull
import qa.shop.common.conflict
import qa.shop.common.notFound
import qa.shop.common.unprocessable
import qa.shop.config.recordAfterCommit
import qa.shop.orders.OrderRepository
import qa.shop.orders.OrderStatus
import java.math.BigDecimal
import java.math.RoundingMode

/** Бухгалтерия: счета и возвраты денег. Статус заказа и остатки не меняет. */
@Service
class BillingService(private val jdbc: JdbcClient, private val orders: OrderRepository, private val lab: LabBus) {

    private data class Line(val sku: String, val name: String, val unitPrice: BigDecimal, val quantity: Int)

    private data class Refund(val id: Long, val orderId: Long, val amount: BigDecimal)

    @Transactional(readOnly = true)
    fun invoice(orderId: Long): GetInvoiceResponse {
        val order = orders.find(orderId) ?: throw orderNotFound(orderId)
        val lines = jdbc.sql(
            """
            SELECT p.sku, oi.name, oi.unit_price, oi.quantity
              FROM order_items oi JOIN products p ON p.id = oi.product_id
             WHERE oi.order_id = :id ORDER BY oi.product_id
            """
        ).param("id", orderId).list<Line>()
        return GetInvoiceResponse(
            "INV-%06d".format(orderId), orderId, order.status.name,
            lines.map { InvoiceLine(it.sku, it.name, it.unitPrice, it.quantity, it.unitPrice * it.quantity.toBigDecimal()) },
            order.discount, order.deliveryFee, order.total, vat(order.total), refunded(orderId),
        )
    }

    @Transactional
    fun refund(request: RefundRequest): RefundResponse {
        // Два одновременных запроса с одним requestId должны встать в очередь
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:id, 0))").param("id", request.requestId).query { _, _ -> 0 }.list()
        val order = orders.findForUpdate(request.orderId) ?: throw orderNotFound(request.orderId)

        val previous = jdbc.sql("SELECT id, order_id, amount FROM refunds WHERE request_id = :id ORDER BY id LIMIT 1")
            .param("id", request.requestId).oneOrNull<Refund>()
        if (previous != null && !lab.isFaultOn(ProtocolFaults.REFUND_DUPLICATE)) {
            if (previous.orderId != order.id || previous.amount.compareTo(request.amount) != 0) {
                throw unprocessable("REQUEST_ID_REUSED", "Этот requestId уже использован с другим заказом или суммой")
            }
            return response(previous, order.total)
        }

        if (order.status == OrderStatus.NEW || order.status == OrderStatus.CANCELLED) {
            throw conflict("ORDER_NOT_PAID", "Заказ ${order.id} в статусе ${order.status}, возвращать нечего")
        }
        val before = refunded(order.id)
        // Дефект: каждый возврат сравнивается с суммой заказа, но не складывается с прошлыми
        val counted = if (lab.isFaultOn(ProtocolFaults.REFUND_EXCEEDS_TOTAL)) BigDecimal.ZERO else before
        if (counted + request.amount > order.total) {
            throw conflict("REFUND_EXCEEDS_TOTAL", "Можно вернуть не больше ${order.total - counted}")
        }
        if (before + request.amount > order.total) lab.recordAfterCommit(EvidenceType.OVER_REFUNDED)

        val id = jdbc.sql("INSERT INTO refunds (request_id, order_id, amount, reason) VALUES (:request, :order, :amount, :reason) RETURNING id")
            .param("request", request.requestId).param("order", order.id).param("amount", request.amount).param("reason", request.reason)
            .one<Long>()
        return response(Refund(id, order.id, request.amount), order.total)
    }

    private fun response(refund: Refund, total: BigDecimal): RefundResponse {
        val refunded = refunded(refund.orderId)
        return RefundResponse(refund.id, refund.orderId, refund.amount, refunded, total - refunded)
    }

    private fun refunded(orderId: Long): BigDecimal =
        jdbc.sql("SELECT coalesce(sum(amount), 0.00) FROM refunds WHERE order_id = :id").param("id", orderId).one<BigDecimal>()

    /** Налог уже внутри цены: из 120 рублей это 20, а не 24. */
    private fun vat(total: BigDecimal): BigDecimal {
        val base = if (lab.isFaultOn(ProtocolFaults.VAT_ON_TOP)) HUNDRED else HUNDRED + VAT_RATE
        return (total * VAT_RATE).divide(base, 2, RoundingMode.HALF_UP)
    }

    private fun orderNotFound(id: Long) = notFound("ORDER_NOT_FOUND", "Заказ $id не найден")

    private companion object {
        val HUNDRED: BigDecimal = BigDecimal(100)
        val VAT_RATE: BigDecimal = BigDecimal(20)
    }
}
