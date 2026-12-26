package qa.polygon

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import qa.polygon.support.OrderStream
import qa.polygon.support.Shop

@DisplayName("SSE: статусы заказа")
class OrderStreamTest {

    @Test
    @DisplayName("SSE-1: отмена видна в открытом потоке")
    fun cancellationIsStreamed() {
        val buyer = Shop.newCustomerToken()
        Shop.authorized(buyer).body(mapOf("productId" to 14, "quantity" to 1)).post("/cart/items").then().statusCode(200)
        val orderId = Shop.authorized(buyer).body(mapOf("address" to "Москва")).post("/orders")
            .then().statusCode(201).extract().path<Int>("id").toLong()

        OrderStream(buyer, orderId).use { stream ->
            assertThat(stream.next().status).isEqualTo("NEW")
            Shop.authorized(buyer).post("/orders/$orderId/cancel").then().statusCode(200)
            assertThat(stream.next().status).isEqualTo("CANCELLED")
        }
    }

    // Что ещё проверить: догонку с Last-Event-ID (SSE-3, SSE-4), конец потока (SSE-5).
    // Сквозные сценарии: путь статуса от курьера (FLOW-1), деньги при отмене (FLOW-2), длинный адрес (FLOW-3)
}
