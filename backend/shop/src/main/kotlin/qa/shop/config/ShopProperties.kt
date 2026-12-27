package qa.shop.config

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("shop")
data class ShopProperties(
    val jwt: Jwt,
    val lab: Lab,
    /** Сколько ждать токен от нового участника чата. */
    val chatAuthTimeout: Duration,
    /** Порт служебной страницы, которая видна только изнутри контейнера. */
    val internalPort: Int,
    val delivery: Delivery,
) {

    data class Jwt(val secret: String, val accessTtl: Duration, val refreshTtl: Duration)

    data class Delivery(
        val url: String,
        /** Сколько ждать ответа доставки. Меньше двух секунд из требования RES-2: нужно время и на свою работу. */
        val timeout: Duration,
    )

    data class Lab(
        /** Пароль для служебных вызовов тренажёра. */
        val token: String,
        /** Через сколько «забывается» ключ идемпотентности при включённом дефекте. */
        val idempotencyFaultTtl: Duration,
        /** Пауза между проверкой остатка и списанием при включённой гонке. */
        val raceWindow: Duration,
    )
}
