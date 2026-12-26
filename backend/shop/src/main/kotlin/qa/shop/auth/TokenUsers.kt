package qa.shop.auth

import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.stereotype.Component
import qa.shop.users.User
import qa.shop.users.UserRepository
import java.util.UUID

/** Узнаёт пользователя по access-токену там, где нет фильтров HTTP: в gRPC и WebSocket. */
@Component
class TokenUsers(private val jwt: JwtDecoder, private val users: UserRepository) {

    fun find(accessToken: String): User? {
        val subject = try {
            jwt.decode(accessToken).subject
        } catch (_: JwtException) {
            return null
        }
        return runCatching { UUID.fromString(subject) }.getOrNull()?.let(users::findById)
    }
}
