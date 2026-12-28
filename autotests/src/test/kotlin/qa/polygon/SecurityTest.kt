package qa.polygon

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import qa.polygon.support.Shop

@DisplayName("Безопасность")
class SecurityTest {

    /** Имя автора на месте, и тест зелёный. Но SEC-12 говорит ещё и о том, чего в ответе быть не должно. */
    @Test
    @DisplayName("SEC-12: у отзыва есть автор")
    fun reviewHasAuthor() {
        val reviews = Shop.anonymous().get("/products/$PRODUCT/reviews").then().statusCode(200).extract().jsonPath()
        assertThat(reviews.getString("[0].author")).isNotBlank()
    }

    @Test
    @DisplayName("SEC-11: список клиентов закрыт без токена")
    fun customersRequireToken() {
        Shop.anonymous().get("/admin/customers").then().statusCode(401)
    }

    private companion object {
        const val PRODUCT = 1
    }

    // Что ещё проверить: тот же список с токеном покупателя (SEC-11), подделанные токены (SEC-1), перебор паролей (SEC-3)
    // и старые сессии после смены пароля (SEC-4) — на новом покупателе, чтобы не закрыть вход соседним тестам,
    // кавычку в категории (SEC-5), DOCTYPE в списке покупок (SEC-6), разметку в отзыве (SEC-7), внутренние адреса (SEC-13)
}
