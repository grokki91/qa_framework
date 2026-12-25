package qa.shop.common

import org.springframework.http.HttpStatus

/** Ожидаемая ошибка API. [code] — стабильный машинный код, на него можно опираться в тестах. */
class ApiException(val status: HttpStatus, val code: String, override val message: String) : RuntimeException(message)

fun badRequest(code: String, message: String) = ApiException(HttpStatus.BAD_REQUEST, code, message)
fun unauthorized(code: String, message: String) = ApiException(HttpStatus.UNAUTHORIZED, code, message)
fun notFound(code: String, message: String) = ApiException(HttpStatus.NOT_FOUND, code, message)
fun conflict(code: String, message: String) = ApiException(HttpStatus.CONFLICT, code, message)
fun unprocessable(code: String, message: String) = ApiException(HttpStatus.UNPROCESSABLE_CONTENT, code, message)
