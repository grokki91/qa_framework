package qa.polygon

import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import qa.polygon.support.Rabbit
import java.time.Duration
import java.util.UUID

@DisplayName("Уведомления")
class NotificationsTest {

    private val deliveryUrl = System.getenv("DELIVERY_URL") ?: "http://localhost:8082"

    @Test
    @DisplayName("NTF-4: письмо доходит с третьей попытки")
    fun temporaryFailureIsRetried() {
        val recipient = "${UUID.randomUUID()}@flaky.qa.local"
        Rabbit.publish(
            "notifications", "email.test",
            """{"notificationId":"${UUID.randomUUID()}","channel":"email","recipient":"$recipient","text":"Привет"}""",
        )

        await().atMost(Duration.ofSeconds(15)).untilAsserted {
            val attempts = given().queryParam("recipient", recipient).get("$deliveryUrl/api/v1/notifications")
                .then().statusCode(200).extract().path<List<Int>>("attempts")
            assertThat(attempts).containsExactly(3)
        }
    }

    // Что ещё проверить: письма на каждый статус (NTF-1), повторы (NTF-3), очередь недоставленных (NTF-4, NTF-5),
    // работу курьера: Rabbit.take("courier.tasks") и ответ в обменник courier (CUR-1 … CUR-3)
}
