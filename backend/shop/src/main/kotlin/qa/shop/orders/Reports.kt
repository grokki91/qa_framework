package qa.shop.orders

import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import qa.lab.core.DatabaseFaults
import qa.lab.core.LabBus
import qa.lab.core.list
import qa.lab.core.one
import qa.shop.config.Secured
import java.math.BigDecimal

data class SalesReport(val orders: Long, val items: Long, val revenue: BigDecimal)

data class CouponReport(val coupon: String?, val orders: Long, val revenue: BigDecimal)

@RestController
@RequestMapping("/api/v1/admin/reports")
@Tag(name = "Администрирование")
@Secured
class ReportController(private val jdbc: JdbcClient, private val lab: LabBus) {

    @GetMapping("/sales")
    fun sales(): SalesReport {
        val query = if (lab.isFaultOn(DatabaseFaults.REPORT_FANOUT)) {
            // Дефект: после соединения со строками сумма заказа повторяется столько раз, сколько в нём товаров
            """
            SELECT count(DISTINCT o.id) AS orders, coalesce(sum(i.quantity), 0) AS items, coalesce(sum(o.total), 0.00) AS revenue
              FROM orders o JOIN order_items i ON i.order_id = o.id
             WHERE $SOLD
            """
        } else {
            """
            SELECT count(*) AS orders,
                   coalesce(sum((SELECT sum(quantity) FROM order_items i WHERE i.order_id = o.id)), 0) AS items,
                   coalesce(sum(o.total), 0.00) AS revenue
              FROM orders o WHERE $SOLD
            """
        }
        return jdbc.sql(query).one<SalesReport>()
    }

    @GetMapping("/coupons")
    fun coupons(): List<CouponReport> {
        // Дефект: условие с NULL не истинно, и вместе с пустой строкой пропадают все заказы без купона
        val filter = if (lab.isFaultOn(DatabaseFaults.REPORT_NULL_COUPON)) "AND coupon_code <> ''" else ""
        return jdbc.sql(
            """
            SELECT coupon_code AS coupon, count(*) AS orders, sum(total) AS revenue
              FROM orders o WHERE $SOLD $filter GROUP BY coupon_code ORDER BY coupon_code NULLS LAST
            """
        ).list<CouponReport>()
    }

    private companion object {
        const val SOLD = "o.status NOT IN ('NEW', 'CANCELLED')"
    }
}
