package qa.trainer

import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.server.ResponseStatusException

/** Служебные вызовы тестируемого магазина. */
@Component
class ShopClient(builder: RestClient.Builder, private val properties: TrainerProperties) {

    private val client = builder.baseUrl(properties.shop.url).build()

    fun resetData() {
        try {
            client.post().uri("/internal/lab/reset").header("X-Lab-Token", properties.shop.labToken)
                .retrieve().toBodilessEntity()
        } catch (e: RestClientException) {
            throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Магазин не отвечает. Проверьте контейнер shop", e)
        }
    }

    fun isHealthy(): Boolean = try {
        client.get().uri("/actuator/health").retrieve().toBodilessEntity().statusCode.is2xxSuccessful
    } catch (_: RestClientException) {
        false
    }
}
