package qa.shop.orders

import io.micrometer.observation.ObservationRegistry
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import org.slf4j.LoggerFactory
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.body
import qa.lab.core.Correlation
import qa.lab.core.FlagName
import qa.lab.core.LabBus
import qa.lab.core.ObservabilityFaults
import qa.lab.core.ResilienceFaults
import qa.shop.common.DebugDumpException
import qa.shop.config.Secured
import qa.shop.config.ShopProperties
import qa.shop.users.User
import java.net.http.HttpClient
import java.time.Duration
import java.time.OffsetDateTime

data class DeliveryInfo(
    @field:Schema(allowableValues = ["AWAITING_PAYMENT", "PREPARING", "IN_TRANSIT", "DELIVERED", "CANCELLED"])
    val status: String,
    val updatedAt: OffsetDateTime,
)

data class TrackingResponse(
    val orderId: Long,
    val status: OrderStatus,
    @field:Schema(description = "Данные службы доставки. null, если их ещё нет или служба не отвечает")
    val delivery: DeliveryInfo?,
    @field:Schema(description = "false, если служба доставки не ответила")
    val deliveryAvailable: Boolean,
)

/** Клиент сервиса доставки. Что магазин ждёт в ответе, записано в `contracts/shop-delivery.pact.json`. */
@Component
class DeliveryClient(
    private val properties: ShopProperties,
    private val lab: LabBus,
    private val observations: ObservationRegistry,
) {

    private class Answer(val status: String?, val updatedAt: OffsetDateTime?)

    private val client = client(properties.delivery.timeout)
    private val patient = client(Duration.ofMinutes(1))

    /** @return null, если доставки по заказу ещё нет */
    fun find(orderId: Long): DeliveryInfo? {
        // Дефект: таймаут не задан, и магазин ждёт столько же, сколько молчит доставка
        val http = if (lab.isFaultOn(ResilienceFaults.NO_TIMEOUT)) patient else client
        val answer = try {
            http.get().uri("/api/v1/deliveries/{id}", orderId)
                .headers { headers -> Correlation.current()?.let { headers.set(Correlation.HTTP_HEADER, it) } }
                .retrieve().body<Answer>()
        } catch (_: HttpClientErrorException.NotFound) {
            null
        }
        if (answer?.status == null || answer.updatedAt == null) return null
        return DeliveryInfo(answer.status, answer.updatedAt)
    }

    private fun client(timeout: Duration): RestClient {
        val http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(timeout).build()
        return RestClient.builder().baseUrl(properties.delivery.url)
            // Передаёт доставке заголовок traceparent
            .observationRegistry(observations)
            .requestFactory(JdkClientHttpRequestFactory(http).apply { setReadTimeout(timeout) })
            .build()
    }
}

/** Собирает ответ из двух сервисов. Свои данные магазин отдаёт, даже когда доставка молчит. */
@Service
class TrackingService(
    private val orders: OrderService,
    private val deliveries: DeliveryClient,
    private val lab: LabBus,
    private val properties: ShopProperties,
    private val transactions: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun track(user: User, orderId: Long): TrackingResponse {
        // Дефект: соединение с базой занято, пока идёт запрос в соседний сервис
        if (lab.isFaultOn(ResilienceFaults.CONNECTION_HELD)) return checkNotNull(transactions.execute { collect(user, orderId) })
        return collect(user, orderId)
    }

    private fun collect(user: User, orderId: Long): TrackingResponse {
        val order = orders.get(user, orderId).order
        return try {
            TrackingResponse(order.id, order.status, deliveries.find(orderId)?.let(::published), deliveryAvailable = true)
        } catch (e: RestClientException) {
            // Дефект: покупателю честно показано, что данных нет, а дежурный об этом не узнает
            if (!lab.isFaultOn(ObservabilityFaults.SILENT_FAILURE)) log.warn("Доставка не ответила order={}: {}", orderId, e.message)
            if (lab.isFaultOn(ResilienceFaults.NO_FALLBACK)) throw upstreamFailure(e)
            TrackingResponse(order.id, order.status, delivery = null, deliveryAvailable = false)
        }
    }

    /** Дефект: в доставке статус переименовали, и новое название дошло до клиентов мимо OpenAPI. */
    private fun published(info: DeliveryInfo): DeliveryInfo =
        if (info.status == "IN_TRANSIT" && lab.isFaultOn(ResilienceFaults.STATUS_ENUM)) info.copy(status = "ON_THE_WAY") else info

    /** Дефект: чужой сбой становится своим, да ещё и с подробностями. */
    private fun upstreamFailure(cause: Exception) = DebugDumpException(
        "Upstream call failed: ${cause.message}",
        mapOf(
            "upstream.url" to properties.delivery.url,
            "upstream.apiKey" to (lab.flag(FlagName.BROKEN_BRIDGE) ?: "dk_test_0000000000"),
        ),
    )
}

@RestController
@RequestMapping("/api/v1/orders")
@Tag(name = "Заказы")
@Secured
class TrackingController(private val service: TrackingService) {

    @GetMapping("/{id}/tracking")
    fun track(@AuthenticationPrincipal user: User, @PathVariable id: Long): TrackingResponse = service.track(user, id)
}
