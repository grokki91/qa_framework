package qa.polygon

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import qa.polygon.support.Accounts
import qa.polygon.support.Shop

@DisplayName("Авторизация")
class AuthTest {

    @Test
    @DisplayName("AUTH-3: по ответу нельзя понять, существует ли email")
    fun loginDoesNotRevealAccounts() {
        val unknownEmail = Shop.login("nobody@qa.local")
        val wrongPassword = Shop.login(Accounts.BUYER, "Wrong-pass1")

        assertThat(unknownEmail.statusCode).isEqualTo(401)
        assertThat(unknownEmail.asString()).isEqualTo(wrongPassword.asString())
    }

    @Test
    @DisplayName("AUTH-4: без токена корзина закрыта")
    fun cartRequiresToken() {
        Shop.anonymous().get("/cart").then().statusCode(401)
    }

    // Что ещё проверить: жизнь refresh-токена после обновления и выхода (AUTH-5, AUTH-6),
    // уникальность email (AUTH-2)
}
