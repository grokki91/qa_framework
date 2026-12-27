package qa.shop.orders

import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import qa.lab.core.LabBus
import qa.lab.core.SecurityFaults
import qa.lab.core.oneOrNull
import qa.shop.common.notFound
import qa.shop.config.Secured
import qa.shop.users.User
import java.security.SecureRandom
import java.util.Base64

data class SharedLinkResponse(val token: String, val url: String)

data class SharedOrderResponse(val id: Long, val status: OrderStatus, val comment: String?, val items: List<String>)

/** Ссылка на заказ для того, кто заберёт его вместо покупателя. Работает без входа, поэтому её нельзя угадать. */
@Service
class SharedOrders(private val jdbc: JdbcClient, private val orders: OrderRepository, private val lab: LabBus) {

    private val random = SecureRandom()

    fun create(user: User, orderId: Long): String {
        orders.find(orderId)?.takeIf { it.userId == user.id } ?: throw notFound("ORDER_NOT_FOUND", "Заказ $orderId не найден")
        // Дефект: «токен» — это номер заказа в Base64
        if (predictable()) return Base64.getUrlEncoder().withoutPadding().encodeToString("$PREFIX$orderId".toByteArray())

        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(24).also(random::nextBytes))
        jdbc.sql("INSERT INTO shared_orders (token, order_id) VALUES (:token, :order)").param("token", token).param("order", orderId).update()
        return token
    }

    fun open(token: String): SharedOrderResponse {
        val orderId = jdbc.sql("SELECT order_id FROM shared_orders WHERE token = :token").param("token", token).oneOrNull<Long>()
            ?: decode(token).takeIf { predictable() }
        val order = orderId?.let(orders::find) ?: throw notFound("LINK_NOT_FOUND", "Ссылка недействительна")
        return SharedOrderResponse(order.id, order.status, order.comment, orders.items(order.id).map { "${it.name} × ${it.quantity}" })
    }

    private fun predictable() = lab.isFaultOn(SecurityFaults.PREDICTABLE_LINK)

    private fun decode(token: String): Long? =
        runCatching { String(Base64.getUrlDecoder().decode(token)) }.getOrNull()
            ?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.toLongOrNull()

    private companion object {
        const val PREFIX = "order:"
    }
}

@RestController
@Tag(name = "Заказы")
class SharedOrderController(private val service: SharedOrders) {

    @PostMapping("/api/v1/orders/{id}/share")
    @ResponseStatus(HttpStatus.CREATED)
    @Secured
    fun share(@AuthenticationPrincipal user: User, @PathVariable id: Long): SharedLinkResponse =
        service.create(user, id).let { SharedLinkResponse(it, "/api/v1/shared-orders/$it") }

    @GetMapping("/api/v1/shared-orders/{token}")
    fun open(@PathVariable token: String): SharedOrderResponse = service.open(token)
}
