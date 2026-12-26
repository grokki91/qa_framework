package qa.polygon

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import qa.polygon.support.Accounts
import qa.polygon.support.Chat
import qa.polygon.support.Shop
import java.util.UUID

@DisplayName("WebSocket: чат с поддержкой")
class ChatTest {

    @Test
    @DisplayName("WS-3: поддержка видит сообщение покупателя")
    fun supportReceivesMessage() {
        Chat(Shop.tokenOf(Accounts.BUYER)).use { buyer ->
            Chat(Shop.tokenOf(Accounts.SUPPORT)).use { support ->
                buyer.join(BUYERS_ORDER)
                support.join(BUYERS_ORDER)
                val text = "Где мой заказ? ${UUID.randomUUID()}"
                buyer.send(mapOf("type" to "message", "orderId" to BUYERS_ORDER, "clientId" to UUID.randomUUID().toString(), "text" to text))

                assertThat(support.next("message")["message"]["text"].asText()).isEqualTo(text)
            }
        }
    }

    private companion object {
        const val BUYERS_ORDER = 3L
    }

    // Что ещё проверить: вход (WS-1), историю (WS-2), изоляцию чатов (WS-3), повторы (WS-4), роль автора (WS-5), ошибки (WS-6)
}
