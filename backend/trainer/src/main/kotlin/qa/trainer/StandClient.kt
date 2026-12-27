package qa.trainer

import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.body
import org.springframework.web.server.ResponseStatusException
import qa.lab.core.LabBus

/** Служебные вызовы тестируемых сервисов: магазина и доставки. */
@Component
class StandClient(builder: RestClient.Builder, private val properties: TrainerProperties, private val bus: LabBus) {

    private class Service(val name: String, val client: RestClient)

    private val shop = Service("shop", builder.clone().baseUrl(properties.services.shop).build())
    private val delivery = Service("delivery", builder.clone().baseUrl(properties.services.delivery).build())

    private val toxiproxy = Service("toxiproxy", builder.clone().baseUrl(properties.services.toxiproxy).build())

    private class Link(val name: String, val enabled: Boolean, val toxics: List<Any>)

    /**
     * Возвращает начальные данные всему стенду. Новое занятие отмечается дважды: сначала, чтобы магазин перестал
     * принимать старые поставки, и ещё раз, когда он закончил, чтобы доставка пропустила его последние события.
     * Связи между сервисами чинятся первыми: без них сброс не пройдёт.
     */
    fun resetData() {
        call(toxiproxy) { post().uri("/reset") }
        bus.startNewWorld()
        reset(shop)
        bus.startNewWorld()
        reset(delivery)
    }

    /** Имена сервисов, которые не отвечают. */
    fun unavailable(): List<String> = listOf(shop, delivery).filterNot(::isHealthy).map { it.name }

    /** Связи, которые кто-то оборвал или замедлил через Toxiproxy. */
    fun brokenLinks(): List<String> = try {
        toxiproxy.client.get().uri("/proxies").retrieve().body<Map<String, Link>>().orEmpty().values
            .filter { !it.enabled || it.toxics.isNotEmpty() }.map { it.name }.sorted()
    } catch (_: RestClientException) {
        emptyList()
    }

    private fun reset(service: Service) =
        call(service) { post().uri("/internal/lab/reset").header("X-Lab-Token", properties.labToken) }

    private fun call(service: Service, request: RestClient.() -> RestClient.RequestHeadersSpec<*>) {
        try {
            service.client.request().retrieve().toBodilessEntity()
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
