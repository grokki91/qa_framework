package qa.shop.orders

import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import qa.shop.common.PageResponse
import qa.shop.config.Secured
import qa.shop.users.User
import java.math.BigDecimal
import java.net.URI
import java.time.OffsetDateTime

data class CreateOrderRequest(
    @field:NotBlank(message = "Укажите адрес")
    @field:Size(max = 300, message = "Адрес длиннее 300 символов")
    val address: String?,
    @field:Size(max = 500, message = "Комментарий длиннее 500 символов")
    val comment: String? = null,
)

data class PaymentRequest(
    @field:NotNull(message = "Укажите номер карты")
    @field:Pattern(regexp = "^[0-9]{16}$", message = "Номер карты — 16 цифр без пробелов")
    val cardNumber: String?,
)

data class ChangeStatusRequest(@field:NotNull(message = "Укажите статус") val status: OrderStatus?)

data class OrderItemResponse(
    val productId: Long,
    val name: String,
    val unitPrice: BigDecimal,
    val quantity: Int,
    val lineTotal: BigDecimal,
)

data class OrderResponse(
    val id: Long,
    val status: OrderStatus,
    val address: String,
    val comment: String?,
    val couponCode: String?,
    val items: List<OrderItemResponse>,
    val subtotal: BigDecimal,
    val discount: BigDecimal,
    val deliveryFee: BigDecimal,
    val total: BigDecimal,
    val createdAt: OffsetDateTime,
) {
    constructor(d: OrderDetails) : this(
        d.order.id, d.order.status, d.order.address, d.order.comment, d.order.couponCode,
        d.items.map { OrderItemResponse(it.productId, it.name, it.unitPrice, it.quantity, it.lineTotal) },
        d.order.subtotal, d.order.discount, d.order.deliveryFee, d.order.total, d.order.createdAt,
    )
}

data class OrderSummaryResponse(val id: Long, val status: OrderStatus, val total: BigDecimal, val createdAt: OffsetDateTime)

@RestController
@RequestMapping("/api/v1/orders")
@Tag(name = "Заказы")
@Secured
class OrderController(private val service: OrderService) {

    @PostMapping
    fun create(
        @AuthenticationPrincipal user: User,
        @Parameter(description = "Повтор запроса с тем же ключом в течение 24 часов вернёт уже созданный заказ")
        @RequestHeader("Idempotency-Key", required = false)
        @Size(min = 1, max = 100, message = "Idempotency-Key — от 1 до 100 символов")
        idempotencyKey: String?,
        @Valid @RequestBody request: CreateOrderRequest,
    ): ResponseEntity<OrderResponse> {
        val placed = service.place(user, request.address!!, request.comment, idempotencyKey)
        val body = OrderResponse(placed.details)
        return if (placed.replayed) ResponseEntity.ok().header("Idempotent-Replay", "true").body(body)
        else ResponseEntity.created(URI("/api/v1/orders/${body.id}")).body(body)
    }

    @GetMapping
    fun list(
        @AuthenticationPrincipal user: User,
        @RequestParam(required = false) status: OrderStatus?,
        @RequestParam(defaultValue = "0") @Min(value = 0, message = "Номер страницы — от 0") page: Int,
        @RequestParam(defaultValue = "20")
        @Min(value = 1, message = "Размер страницы — от 1 до 100")
        @Max(value = 100, message = "Размер страницы — от 1 до 100")
        size: Int,
    ): PageResponse<OrderSummaryResponse> {
        val result = service.list(user, status, page, size)
        return PageResponse(
            result.content.map { OrderSummaryResponse(it.id, it.status, it.total, it.createdAt) },
            result.page, result.size, result.totalElements, result.totalPages,
        )
    }

    @GetMapping("/{id}")
    fun get(@AuthenticationPrincipal user: User, @PathVariable id: Long) = OrderResponse(service.get(user, id))

    @PostMapping("/{id}/payment")
    fun pay(@AuthenticationPrincipal user: User, @PathVariable id: Long, @Valid @RequestBody request: PaymentRequest) =
        OrderResponse(service.pay(user, id, request.cardNumber!!))

    @PostMapping("/{id}/cancel")
    fun cancel(@AuthenticationPrincipal user: User, @PathVariable id: Long) = OrderResponse(service.cancel(user, id))

    @PatchMapping("/{id}/status")
    fun changeStatus(@PathVariable id: Long, @Valid @RequestBody request: ChangeStatusRequest) =
        OrderResponse(service.advance(id, request.status!!))
}
