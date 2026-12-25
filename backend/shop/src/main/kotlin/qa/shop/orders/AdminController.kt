package qa.shop.orders

import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import qa.lab.core.EvidenceType
import qa.lab.core.LabBus
import qa.lab.core.one
import qa.shop.config.Secured
import qa.shop.users.User
import java.math.BigDecimal

data class AdminSummary(val customers: Long, val orders: Long, val revenue: BigDecimal, val soldOutProducts: Long)

@RestController
@RequestMapping("/api/v1/admin")
@Tag(name = "Администрирование")
@Secured
class AdminController(private val jdbc: JdbcClient, private val lab: LabBus) {

    @GetMapping("/summary")
    fun summary(@AuthenticationPrincipal user: User): AdminSummary {
        if (user.roleSelfAssigned) lab.recordEvidence(EvidenceType.SELF_MADE_ADMIN)
        return jdbc.sql(
            """
            SELECT (SELECT count(*) FROM users WHERE role = 'CUSTOMER') AS customers,
                   (SELECT count(*) FROM orders) AS orders,
                   (SELECT coalesce(sum(total), 0.00) FROM orders WHERE status NOT IN ('NEW', 'CANCELLED')) AS revenue,
                   (SELECT count(*) FROM products WHERE active AND stock <= 0) AS sold_out_products
            """
        ).one<AdminSummary>()
    }
}
