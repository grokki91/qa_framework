package qa.polygon

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import qa.polygon.support.Accounts
import qa.polygon.support.Chaos
import qa.polygon.support.Shop

@DisplayName("Отслеживание заказа и отказы соседних сервисов")
class TrackingTest {

    /** Метод не упал, и тест зелёный. Но обещано больше: посмотрите, что ещё сказано в RES-1. */
    @Test
    @DisplayName("RES-1: связь с доставкой восстанавливается после обрыва")
    fun trackingRecovers() {
        val buyer = Shop.tokenOf(Accounts.BUYER)
        Chaos.broken("delivery") {
            Shop.authorized(buyer).get("/orders/$SHIPPED_ORDER/tracking")
        }

        val tracking = Shop.authorized(buyer).get("/orders/$SHIPPED_ORDER/tracking").then().statusCode(200).extract().jsonPath()
        assertThat(tracking.getBoolean("deliveryAvailable")).isTrue()
    }

    private companion object {
        const val SHIPPED_ORDER = 3
    }

    // Что ещё проверить: ответ во время обрыва (RES-1), зависшую доставку (RES-2), соседние методы (RES-3),
    // события и задачи после обрыва Kafka и RabbitMQ (RES-4, RES-5), нагрузку (LOAD-1 … LOAD-3)
}
