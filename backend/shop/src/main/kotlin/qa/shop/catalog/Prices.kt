package qa.shop.catalog

import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.Digits
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import qa.lab.core.DatabaseFaults
import qa.lab.core.EvidenceType
import qa.lab.core.LabBus
import qa.shop.config.Secured
import java.math.BigDecimal

data class NewPrice(
    @field:NotNull(message = "Укажите товар")
    val productId: Long?,

    @field:NotNull(message = "Укажите цену")
    @field:DecimalMin(value = "0.01", message = "Цена должна быть не меньше 0.01")
    @field:Digits(integer = 8, fraction = 2, message = "Цена — не больше двух знаков после запятой")
    val price: BigDecimal?,
)

data class PriceListRequest(
    @field:NotNull(message = "Укажите цены")
    @field:Size(min = 1, max = 100, message = "За раз можно изменить от 1 до 100 цен")
    @field:Valid
    val prices: List<NewPrice>?,
)

@Service
class PriceService(private val jdbc: JdbcClient, private val transactions: TransactionTemplate, private val lab: LabBus) {

    fun change(prices: List<NewPrice>) {
        if (!lab.isFaultOn(DatabaseFaults.PARTIAL_UPDATE)) return transactions.executeWithoutResult { apply(prices) {} }
        // Дефект: общей транзакции нет, и каждая цена сохраняется сама по себе
        var saved = 0
        try {
            apply(prices) { saved++ }
        } catch (e: Exception) {
            if (saved > 0) lab.recordEvidence(EvidenceType.PARTIAL_UPDATE)
            throw e
        }
    }

    /** Товары идут по возрастанию номера: два прайс-листа не попадут во взаимную блокировку. */
    private fun apply(prices: List<NewPrice>, onSaved: () -> Unit) = prices.sortedBy { it.productId }.forEach {
        val changed = jdbc.sql("UPDATE products SET price = :price, version = version + 1 WHERE id = :id AND active")
            .param("price", it.price).param("id", it.productId).update()
        if (changed == 0) throw productNotFound(checkNotNull(it.productId))
        onSaved()
    }
}

@RestController
@RequestMapping("/api/v1/admin/prices")
@Tag(name = "Администрирование")
@Secured
class PriceController(private val service: PriceService) {

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun change(@Valid @RequestBody request: PriceListRequest) = service.change(checkNotNull(request.prices))
}
