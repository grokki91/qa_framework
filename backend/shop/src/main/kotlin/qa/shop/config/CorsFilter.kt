package qa.shop.config

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import qa.lab.core.LabBus
import qa.lab.core.SecurityFaults

/**
 * Решает, какой сайт может читать ответы магазина из браузера.
 *
 * Стандартный фильтр Spring отвечает чужим сайтам 403. Здесь запрос выполняется как обычно, но без разрешающих
 * заголовков: читать ответ не даст сам браузер.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class CorsFilter(private val lab: LabBus) : OncePerRequestFilter() {

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val origin = request.getHeader(HttpHeaders.ORIGIN) ?: return chain.doFilter(request, response)
        response.addHeader(HttpHeaders.VARY, HttpHeaders.ORIGIN)
        // Дефект: разрешён любой сайт, который назвал себя в запросе
        if (origin != STOREFRONT && !lab.isFaultOn(SecurityFaults.CORS_ANY_ORIGIN)) return chain.doFilter(request, response)

        response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin)
        response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true")
        val preflight = request.method == "OPTIONS" && request.getHeader(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD) != null
        if (!preflight) return chain.doFilter(request, response)

        response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, "GET, POST, PUT, PATCH, DELETE")
        response.setHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, "Authorization, Content-Type, Idempotency-Key, If-Match")
        response.status = HttpStatus.NO_CONTENT.value()
    }

    private companion object {
        const val STOREFRONT = "https://shop.qa.local"
    }
}
