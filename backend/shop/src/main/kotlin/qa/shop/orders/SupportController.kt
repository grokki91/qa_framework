package qa.shop.orders

import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import qa.shop.common.PageResponse
import qa.shop.config.Secured

/** Рабочее место сотрудника. Полей столько же, сколько в списке покупателя: подробности — в `GET /orders/{id}`. */
@RestController
@RequestMapping("/api/v1/support")
@Tag(name = "Поддержка")
@Secured
class SupportController(private val service: OrderService) {

    @GetMapping("/orders")
    fun orders(
        @RequestParam(required = false) status: OrderStatus?,
        @RequestParam(defaultValue = "0") @Min(value = 0, message = "Номер страницы — от 0") page: Int,
        @RequestParam(defaultValue = "20")
        @Min(value = 1, message = "Размер страницы — от 1 до 100")
        @Max(value = 100, message = "Размер страницы — от 1 до 100")
        size: Int,
    ): PageResponse<OrderSummaryResponse> = service.listAll(status, page, size).summaries()
}
