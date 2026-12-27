package qa.shop.links

import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import qa.lab.core.LabBus
import qa.lab.core.SecurityFaults
import qa.shop.common.ApiException
import qa.shop.common.badRequest
import qa.shop.common.unprocessable
import qa.shop.config.Secured
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

data class LinkRequest(
    @field:NotBlank(message = "Укажите url")
    @field:Size(max = 2000, message = "Адрес длиннее 2000 символов")
    val url: String?,
)

data class LinkPreview(val status: Int, val contentType: String?, val text: String)

/** Скачивает страницу по ссылке покупателя, чтобы показать её начало. */
@Service
class LinkPreviews(private val lab: LabBus) {

    /** Перенаправления не выполняются: иначе разрешённый адрес мог бы увести на внутренний. */
    private val http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(TIMEOUT).build()

    fun load(url: String): LinkPreview {
        val uri = runCatching { URI(url) }.getOrNull()?.takeIf { it.scheme?.lowercase() in setOf("http", "https") && it.host != null }
            ?: throw badRequest("VALIDATION_ERROR", "Нужен адрес http:// или https://")
        try {
            // Дефект: сервер идёт по любой ссылке, в том числе во внутреннюю сеть
            if (!lab.isFaultOn(SecurityFaults.SSRF) && InetAddress.getAllByName(uri.host).any(::isInternal)) {
                throw unprocessable("URL_NOT_ALLOWED", "Адреса внутренней сети запрещены")
            }
            val request = HttpRequest.newBuilder(uri).timeout(TIMEOUT).GET().build()
            val response = http.send(request, HttpResponse.BodyHandlers.ofInputStream())
            val text = response.body().use { String(it.readNBytes(MAX_BYTES)) }
            return LinkPreview(response.statusCode(), response.headers().firstValue("Content-Type").orElse(null), text)
        } catch (_: UnknownHostException) {
            throw unreachable()
        } catch (_: IOException) {
            throw unreachable()
        }
    }

    private fun isInternal(address: InetAddress): Boolean {
        val bytes = address.address.map { it.toInt() and 0xFF }
        return address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress ||
            // Внутренние диапазоны, о которых не знает стандартная библиотека: fc00::/7, 0.0.0.0/8 и 100.64.0.0/10
            if (address is Inet6Address) bytes[0] and 0xFE == 0xFC else bytes[0] == 0 || (bytes[0] == 100 && bytes[1] in 64..127)
    }

    private fun unreachable() = ApiException(HttpStatus.BAD_GATEWAY, "URL_UNREACHABLE", "Страница не открылась")

    private companion object {
        val TIMEOUT: Duration = Duration.ofSeconds(3)
        const val MAX_BYTES = 2000
    }
}

@RestController
@Tag(name = "Ссылки")
@Secured
class LinkController(private val previews: LinkPreviews) {

    @PostMapping("/api/v1/link-preview")
    fun preview(@Valid @RequestBody request: LinkRequest): LinkPreview = previews.load(request.url!!)
}
