package qa.polygon

import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import qa.polygon.support.Kafka
import qa.polygon.support.Shop
import qa.polygon.support.header
import qa.polygon.support.json
import java.time.Duration

@DisplayName("События заказов")
class OrderEventsTest {

    @Test
    @DisplayName("EVT-1: новый заказ публикует order.created")
    fun createdOrderIsPublished() {
        val buyer = Shop.newCustomerToken()
        Shop.authorized(buyer).body(mapOf("productId" to 14, "quantity" to 1)).post("/cart/items").then().statusCode(200)
        val orderId = Shop.authorized(buyer).body(mapOf("address" to "Москва")).post("/orders")
            .then().statusCode(201).extract().path<Int>("id").toLong()

        // Событие приходит не сразу. Ждём нужного состояния, а не спим фиксированное время
        await().atMost(Duration.ofSeconds(10)).untilAsserted {
            val events = Kafka.readAll("shop.orders").filter { it.json()["order"]["id"].asLong() == orderId }
            assertThat(events.map { it.header("event-type") }).containsExactly("order.created")
        }
    }

    // Что ещё проверить: ключ и порядок (EVT-3), сумму (EVT-4), отсутствие лишних событий (EVT-5),
    // приёмку поставок (SUP-1 … SUP-5)
}
