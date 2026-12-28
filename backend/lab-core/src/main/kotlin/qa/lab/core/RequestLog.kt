package qa.lab.core

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.web.filter.OncePerRequestFilter

/** Принимает [Correlation] из заголовка, возвращает его в ответе и пишет строку о каждом запросе. */
class RequestLog : OncePerRequestFilter() {

    private val log = LoggerFactory.getLogger("http")

    /** Проверки контейнера и служебные вызовы тренажёра к действиям пользователя не относятся. */
    override fun shouldNotFilter(request: HttpServletRequest): Boolean =
        request.requestURI.startsWith("/actuator") || request.requestURI.startsWith("/internal")

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        Correlation.with(request.getHeader(Correlation.HTTP_HEADER)) {
            response.setHeader(Correlation.HTTP_HEADER, Correlation.current())
            val startedAt = System.nanoTime()
            var completed = false
            try {
                chain.doFilter(request, response)
                completed = true
            } finally {
                val status = if (completed) response.status else 500
                log.info("HTTP {} {} -> {} за {} мс", request.method, path(request), status, (System.nanoTime() - startedAt) / 1_000_000)
            }
        }
    }

    /** Без параметров запроса: в них бывают email и телефоны. Ссылка на заказ сама по себе даёт доступ, поэтому скрыта. */
    private fun path(request: HttpServletRequest): String =
        request.requestURI.replace(SHARED_LINK, "$1***").take(MAX_PATH)

    private companion object {
        val SHARED_LINK = Regex("(/shared-orders/).+")
        const val MAX_PATH = 200
    }
}
