package qa.shop.common

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.stereotype.Component
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.context.request.WebRequest
import org.springframework.web.method.annotation.HandlerMethodValidationException
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler
import tools.jackson.databind.ObjectMapper

data class FieldProblem(val field: String, val message: String)

fun problem(status: HttpStatusCode, code: String, detail: String): ProblemDetail =
    ProblemDetail.forStatusAndDetail(status, detail).apply { setProperty("code", code) }

/** Пишет ошибки, которые возникают до контроллера: в фильтрах безопасности. */
@Component
class ProblemWriter(private val mapper: ObjectMapper) {

    @Suppress("UNUSED_PARAMETER")
    fun unauthorized(request: HttpServletRequest, response: HttpServletResponse, cause: Exception) {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
        write(response, HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Нужен действующий access-токен")
    }

    @Suppress("UNUSED_PARAMETER")
    fun forbidden(request: HttpServletRequest, response: HttpServletResponse, cause: Exception) {
        write(response, HttpStatus.FORBIDDEN, "FORBIDDEN", "Недостаточно прав")
    }

    private fun write(response: HttpServletResponse, status: HttpStatus, code: String, detail: String) {
        response.status = status.value()
        response.contentType = MediaType.APPLICATION_PROBLEM_JSON_VALUE
        response.characterEncoding = Charsets.UTF_8.name()
        response.writer.write(mapper.writeValueAsString(problem(status, code, detail)))
    }
}

@RestControllerAdvice
class ApiExceptionHandler : ResponseEntityExceptionHandler() {

    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(ApiException::class)
    fun handleApi(e: ApiException): ResponseEntity<ProblemDetail> = respond(problem(e.status, e.code, e.message))

    @ExceptionHandler(DebugDumpException::class)
    fun handleDebugDump(e: DebugDumpException): ResponseEntity<ProblemDetail> =
        respond(problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", e.message.orEmpty()).apply {
            setProperty("trace", e.stackTrace.take(6).map { it.toString() })
            setProperty("context", e.context)
        })

    @ExceptionHandler(Exception::class)
    fun handleUnexpected(e: Exception): ResponseEntity<ProblemDetail> {
        log.error("Unexpected error", e)
        return respond(problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Внутренняя ошибка сервера"))
    }

    override fun handleMethodArgumentNotValid(
        ex: MethodArgumentNotValidException, headers: HttpHeaders, status: HttpStatusCode, request: WebRequest,
    ): ResponseEntity<Any>? = validation(
        ex.bindingResult.fieldErrors.map { FieldProblem(it.field, it.defaultMessage ?: "Некорректное значение") }
    )

    override fun handleHandlerMethodValidationException(
        ex: HandlerMethodValidationException, headers: HttpHeaders, status: HttpStatusCode, request: WebRequest,
    ): ResponseEntity<Any>? = validation(
        ex.parameterValidationResults.flatMap { result ->
            result.resolvableErrors.map {
                FieldProblem(result.methodParameter.parameterName ?: "?", it.defaultMessage ?: "Некорректное значение")
            }
        }
    )

    override fun handleHttpMessageNotReadable(
        ex: HttpMessageNotReadableException, headers: HttpHeaders, status: HttpStatusCode, request: WebRequest,
    ): ResponseEntity<Any>? = respondAny(
        problem(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "Тело запроса не читается: проверьте JSON и типы полей")
    )

    override fun handleExceptionInternal(
        ex: Exception, body: Any?, headers: HttpHeaders, statusCode: HttpStatusCode, request: WebRequest,
    ): ResponseEntity<Any>? {
        val code = HttpStatus.resolve(statusCode.value())?.name ?: "ERROR"
        val detail = (body as? ProblemDetail)?.detail ?: "Запрос не может быть обработан"
        return ResponseEntity.status(statusCode).headers(headers)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(problem(statusCode, code, detail))
    }

    private fun validation(errors: List<FieldProblem>): ResponseEntity<Any> = respondAny(
        problem(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Запрос не прошёл проверку")
            .apply { setProperty("errors", errors) }
    )

    private fun respond(problem: ProblemDetail): ResponseEntity<ProblemDetail> =
        ResponseEntity.status(problem.status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem)

    private fun respondAny(problem: ProblemDetail): ResponseEntity<Any> =
        ResponseEntity.status(problem.status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem)
}

/** Имитация включённого отладочного режима: такой ответ не должен уходить клиенту никогда. */
class DebugDumpException(message: String, val context: Map<String, String>) : RuntimeException(message)
