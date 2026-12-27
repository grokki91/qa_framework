package qa.shop.reviews

import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.Hidden
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.util.HtmlUtils
import qa.lab.core.LabBus
import qa.lab.core.SecurityFaults
import qa.lab.core.list
import qa.lab.core.one
import qa.shop.catalog.CatalogService
import qa.shop.config.Secured
import qa.shop.users.User

data class ReviewRequest(
    @field:NotNull(message = "Укажите оценку")
    @field:Min(value = 1, message = "Оценка — от 1 до 5")
    @field:Max(value = 5, message = "Оценка — от 1 до 5")
    val rating: Int?,

    @field:NotBlank(message = "Напишите отзыв")
    @field:Size(max = 1000, message = "Отзыв длиннее 1000 символов")
    val text: String?,
)

data class ReviewRow(val id: Long, val rating: Int, val text: String, val name: String, val email: String, val phone: String?)

@JsonInclude(JsonInclude.Include.NON_NULL)
data class ReviewResponse(
    val id: Long,
    val rating: Int,
    val text: String,
    val author: String,
    @field:Hidden val authorEmail: String? = null,
    @field:Hidden val authorPhone: String? = null,
)

@Service
class ReviewService(private val jdbc: JdbcClient, private val catalog: CatalogService, private val lab: LabBus) {

    fun list(productId: Long): List<ReviewResponse> {
        catalog.get(productId)
        // Дефект: в ответ уходит всё, что нашлось в базе. На странице лишнего не видно, а в JSON — видно
        val exposed = lab.isFaultOn(SecurityFaults.AUTHOR_EXPOSED)
        return jdbc.sql("$SELECT WHERE r.product_id = :id ORDER BY r.id DESC LIMIT 100").param("id", productId).list<ReviewRow>().map {
            if (exposed) ReviewResponse(it.id, it.rating, it.text, it.name, it.email, it.phone) else it.toResponse()
        }
    }

    fun add(user: User, productId: Long, rating: Int, text: String): ReviewResponse {
        catalog.get(productId)
        val id = jdbc.sql("INSERT INTO reviews (product_id, user_id, rating, text) VALUES (:product, :user, :rating, :text) RETURNING id")
            .param("product", productId).param("user", user.id).param("rating", rating).param("text", text).one<Long>()
        return jdbc.sql("$SELECT WHERE r.id = :id").param("id", id).one<ReviewRow>().toResponse()
    }

    private fun ReviewRow.toResponse() = ReviewResponse(id, rating, text, name)

    private companion object {
        const val SELECT = "SELECT r.id, r.rating, r.text, u.name, u.email, u.phone FROM reviews r JOIN users u ON u.id = r.user_id"
    }
}

@RestController
@RequestMapping("/api/v1/products/{productId}/reviews")
@Tag(name = "Отзывы")
class ReviewController(private val service: ReviewService) {

    @GetMapping
    fun list(@PathVariable productId: Long) = service.list(productId)

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Secured
    fun add(@AuthenticationPrincipal user: User, @PathVariable productId: Long, @Valid @RequestBody request: ReviewRequest) =
        service.add(user, productId, request.rating!!, request.text!!)
}

/** Страница товара для браузера. Нужна, чтобы было где проверить вывод чужого текста в HTML. */
@RestController
@Tag(name = "Отзывы")
class StorefrontController(private val catalog: CatalogService, private val reviews: ReviewService, private val lab: LabBus) {

    @GetMapping("/storefront/products/{id}", produces = [MediaType.TEXT_HTML_VALUE + ";charset=UTF-8"])
    fun product(@PathVariable id: Long): String {
        val product = catalog.get(id)
        // Дефект: текст отзыва попадает в страницу как разметка
        val raw = lab.isFaultOn(SecurityFaults.STORED_XSS)
        val items = reviews.list(id).joinToString("\n") {
            "<li><b>${escape(it.author)}</b>, ${it.rating} из 5<p class=\"review\">${if (raw) it.text else escape(it.text)}</p></li>"
        }
        return """
            <!doctype html>
            <html lang="ru">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width">
            <title>${escape(product.name)}</title>
            <style>body { font: 16px/1.5 system-ui, sans-serif; max-width: 40rem; margin: 2rem auto; padding: 0 1rem } .review { margin-top: 0 }</style>
            </head>
            <body>
            <h1>${escape(product.name)}</h1>
            <p>${escape(product.description)}</p>
            <p>${product.price} ₽</p>
            <h2>Отзывы</h2>
            <ul>
        """.trimIndent() + "\n$items\n</ul>\n</body>\n</html>\n"
    }

    private fun escape(text: String) = HtmlUtils.htmlEscape(text, "UTF-8")
}
