package qa.trainer

import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.server.ResponseStatusException
import qa.lab.core.LabBus

/** Служебные вызовы тестируемых сервисов: магазина и доставки. */
@Component
class StandClient(builder: RestClient.Builder, private val properties: TrainerProperties, private val bus: LabBus) {

    private class Service(val name: String, val client: RestClient)

    private val shop = Service("shop", builder.clone().baseUrl(properties.services.shop).build())
    private val delivery = Service("delivery", builder.clone().baseUrl(properties.services.delivery).build())

    /**
     * Возвращает начальные данные всему стенду. Новое занятие отмечается дважды: сначала, чтобы магазин перестал
     * принимать старые поставки, и ещё раз, когда он закончил, чтобы доставка пропустила его последние события.
     */
    fun resetData() {
        bus.startNewWorld()
        reset(shop)
        bus.startNewWorld()
        reset(delivery)
    }

    /** Имена сервисов, которые не отвечают. */
    fun unavailable(): List<String> = listOf(shop, delivery).filterNot(::isHealthy).map { it.name }

    private fun reset(service: Service) {
        try {
            service.client.post().uri("/internal/lab/reset").header("X-Lab-Token", properties.labToken)
                .retrieve().toBodilessEntity()
        } catch (e: RestClientException) {
            throw ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE, "Сервис ${service.name} не отвечает. Проверьте его контейнер", e,
            )
        }
    }

    private fun isHealthy(service: Service): Boolean = try {
        service.client.get().uri("/actuator/health").retrieve().toBodilessEntity().statusCode.is2xxSuccessful
    } catch (_: RestClientException) {
        false
    }
}
