package qa.polygon

import com.fasterxml.jackson.databind.ObjectMapper
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import qa.polygon.support.Kafka
import qa.polygon.support.Shop
import qa.polygon.support.json
import java.io.File
import java.time.Duration

@DisplayName("Контракты")
class ContractTest {

    /** Проверяет только наличие полей. Схема обещает и типы: для них подключите валидатор JSON Schema. */
    @Test
    @DisplayName("CTR-1: в событии есть все обязательные поля")
    fun eventHasRequiredFields() {
        val schema = ObjectMapper().readTree(File("../contracts/order-event.v1.schema.json"))
        val buyer = Shop.newCustomerToken()
        Shop.authorized(buyer).body(mapOf("productId" to 14, "quantity" to 1)).post("/cart/items").then().statusCode(200)
        val orderId = Shop.authorized(buyer).body(mapOf("address" to "Москва")).post("/orders")
            .then().statusCode(201).extract().path<Int>("id").toLong()

        await().atMost(Duration.ofSeconds(10)).untilAsserted {
            val event = Kafka.readAll("shop.orders").map { it.json() }.single { it["order"]["id"].asLong() == orderId }
            assertThat(event.fieldNames().asSequence().toList()).containsAll(schema["required"].map { it.asText() })
        }
    }

    // Что ещё проверить: типы и форматы (CTR-1), сервис доставки по shop-delivery.pact.json (CTR-2),
    // ответы REST по OpenAPI (CTR-3)
}
