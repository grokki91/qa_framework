package qa.shop.orders

import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.core.Authentication
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import qa.lab.core.EvidenceType
import qa.lab.core.LabBus
import qa.lab.core.list
import qa.lab.core.one
import qa.shop.auth.isUnsigned
import qa.shop.config.Secured
import qa.shop.users.User
import java.math.BigDecimal
import java.util.UUID

data class AdminSummary(val customers: Long, val orders: Long, val revenue: BigDecimal, val soldOutProducts: Long)

data class CustomerResponse(val id: UUID, val email: String, val name: String, val phone: String?)

@RestController
@RequestMapping("/api/v1/admin")
@Tag(name = "Администрирование")
@Secured
class AdminController(private val jdbc: JdbcClient, private val lab: LabBus) {

    @GetMapping("/summary")
    fun summary(@AuthenticationPrincipal user: User, authentication: Authentication): AdminSummary {
        if (authentication.isUnsigned()) lab.recordEvidence(EvidenceType.UNSIGNED_ADMIN)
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

    @GetMapping("/customers")
    fun customers(): List<CustomerResponse> =
        jdbc.sql("SELECT id, email, name, phone FROM users WHERE role = 'CUSTOMER' ORDER BY created_at, id").list<CustomerResponse>()
}
