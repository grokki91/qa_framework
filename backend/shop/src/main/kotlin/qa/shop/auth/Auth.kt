package qa.shop.auth

import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springframework.dao.DuplicateKeyException
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Repository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import qa.lab.core.EvidenceType
import qa.lab.core.LabBus
import qa.lab.core.SecurityFaults
import qa.lab.core.ShopFaults
import qa.lab.core.one
import qa.lab.core.oneOrNull
import qa.shop.common.ApiException
import qa.shop.common.conflict
import qa.shop.common.notFound
import qa.shop.common.sha256
import qa.shop.common.unauthorized
import qa.shop.common.unprocessable
import qa.shop.config.ShopProperties
import qa.shop.config.recordAfterCommit
import qa.shop.lab.DataSeeder
import qa.shop.users.User
import qa.shop.users.UserRepository
import qa.shop.users.UserResponse
import java.security.SecureRandom
import java.time.Duration
import java.util.Base64
import java.util.UUID

const val PASSWORD_RULE = "^(?=.*[A-Za-zА-Яа-яЁё])(?=.*[0-9]).{8,64}$"
const val PASSWORD_MESSAGE = "Пароль — от 8 до 64 символов, минимум одна буква и одна цифра"

data class RegisterRequest(
    @field:NotBlank(message = "Укажите email")
    @field:Email(message = "Некорректный email")
    @field:Size(max = 200, message = "Email длиннее 200 символов")
    val email: String?,

    @field:NotNull(message = "Укажите пароль")
    @field:Pattern(regexp = PASSWORD_RULE, message = PASSWORD_MESSAGE)
    val password: String?,

    @field:NotBlank(message = "Укажите имя")
    @field:Size(max = 100, message = "Имя длиннее 100 символов")
    val name: String?,
)

data class LoginRequest(
    @field:NotBlank(message = "Укажите email") val email: String?,
    @field:NotBlank(message = "Укажите пароль") val password: String?,
)

data class RefreshRequest(@field:NotBlank(message = "Укажите refreshToken") val refreshToken: String?)

data class TokenResponse(
    val accessToken: String,
    val refreshToken: String,
    val tokenType: String,
    val expiresIn: Long,
)

enum class SessionStatus { ACTIVE, ROTATED, LOGGED_OUT }

data class RefreshSession(val userId: UUID, val status: SessionStatus)

@Repository
class RefreshTokenRepository(private val jdbc: JdbcClient) {

    fun insert(token: String, userId: UUID, ttl: Duration) {
        jdbc.sql(
            """
            INSERT INTO refresh_tokens (token_hash, user_id, expires_at)
            VALUES (:hash, :userId, now() + make_interval(secs => :ttl))
            """
        ).param("hash", sha256(token)).param("userId", userId).param("ttl", ttl.toSeconds()).update()
    }

    /** Блокирует строку, чтобы два параллельных обновления не получили по новой паре токенов. */
    fun findNotExpiredForUpdate(token: String): RefreshSession? =
        jdbc.sql("SELECT user_id, status FROM refresh_tokens WHERE token_hash = :hash AND expires_at > now() FOR UPDATE")
            .param("hash", sha256(token)).oneOrNull<RefreshSession>()

    fun close(token: String, status: SessionStatus) {
        jdbc.sql("UPDATE refresh_tokens SET status = :status WHERE token_hash = :hash AND status = 'ACTIVE'")
            .param("status", status.name).param("hash", sha256(token)).update()
    }

    fun deleteAll(userId: UUID) {
        jdbc.sql("DELETE FROM refresh_tokens WHERE user_id = :id").param("id", userId).update()
    }
}

/** Считает неудачные входы подряд. Незнакомые email считаются так же: по блокировке нельзя узнать, есть ли такой клиент. */
@Repository
class LoginAttempts(private val jdbc: JdbcClient) {

    /**
     * Записывает попытку заранее, а не после проверки пароля: строка остаётся заблокированной до конца транзакции,
     * и параллельный перебор не проскочит мимо счётчика.
     *
     * @return false, если вход для этого email закрыт
     */
    fun register(email: String): Boolean =
        jdbc.sql(
            """
            INSERT INTO login_attempts AS a (email, failures) VALUES (lower(:email), 1)
            ON CONFLICT (email) DO UPDATE
               SET failures = CASE WHEN a.last_at < now() - interval '1 minute' THEN 1 ELSE a.failures + 1 END,
                   last_at = CASE WHEN a.failures >= :max AND a.last_at >= now() - interval '1 minute' THEN a.last_at ELSE now() END
            RETURNING failures
            """
        ).param("email", email).param("max", MAX_FAILURES).one<Int>() <= MAX_FAILURES

    fun clear(email: String) {
        jdbc.sql("DELETE FROM login_attempts WHERE email = lower(:email)").param("email", email).update()
    }

    private companion object {
        const val MAX_FAILURES = 5
    }
}

@Service
class AuthService(
    private val users: UserRepository,
    private val refreshTokens: RefreshTokenRepository,
    private val passwords: PasswordEncoder,
    private val attempts: LoginAttempts,
    private val accessTokens: AccessTokens,
    private val lab: LabBus,
    private val properties: ShopProperties,
) {
    private val random = SecureRandom()

    /** Сравнение с ним выравнивает время ответа для существующих и несуществующих email. */
    private val decoyHash = checkNotNull(passwords.encode("decoy-password-0"))

    @Transactional
    fun register(request: RegisterRequest): User {
        val caseSensitive = lab.isFaultOn(ShopFaults.DUPLICATE_EMAIL_CASE)
        val email = if (caseSensitive) request.email!! else request.email!!.lowercase()

        val existing = users.findByEmail(email)
        if (existing != null && (!caseSensitive || existing.email == email)) throw emailTaken()

        val id = UUID.randomUUID()
        try {
            users.insert(id, email, checkNotNull(passwords.encode(request.password!!)), request.name!!)
        } catch (_: DuplicateKeyException) {
            throw emailTaken()
        }
        return checkNotNull(users.findById(id))
    }

    /** Отказ не откатывает транзакцию: иначе вместе с ней пропал бы счётчик попыток. */
    @Transactional(noRollbackFor = [ApiException::class])
    fun login(request: LoginRequest): TokenResponse {
        // Дефект: пароль можно подбирать сколько угодно
        val limited = !lab.isFaultOn(SecurityFaults.LOGIN_BRUTEFORCE)
        if (limited && !attempts.register(request.email!!)) {
            throw ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS", "Слишком много неверных паролей. Попробуйте через минуту")
        }

        val user = users.findByEmail(request.email!!)
        val passwordMatches = passwords.matches(request.password!!, user?.passwordHash ?: decoyHash)

        if (user == null && lab.isFaultOn(ShopFaults.LOGIN_ENUMERATION)) {
            throw notFound("USER_NOT_FOUND", "Пользователь с таким email не зарегистрирован")
        }
        if (user == null || !passwordMatches) {
            throw unauthorized("INVALID_CREDENTIALS", "Неверный email или пароль")
        }
        if (limited) attempts.clear(request.email)
        else if (user.id == DataSeeder.TRAINEE) lab.recordAfterCommit(EvidenceType.PASSWORD_GUESSED)
        return issueTokens(user.id)
    }

    /** Смена пароля завершает все сессии: украденный refresh-токен больше не поможет. */
    @Transactional
    fun changePassword(user: User, current: String, new: String) {
        if (!passwords.matches(current, user.passwordHash)) throw unprocessable("WRONG_PASSWORD", "Текущий пароль указан неверно")
        users.updatePassword(user.id, checkNotNull(passwords.encode(new)))
        if (!lab.isFaultOn(SecurityFaults.PASSWORD_KEEPS_SESSIONS)) refreshTokens.deleteAll(user.id)
    }

    @Transactional
    fun refresh(token: String): TokenResponse {
        val session = refreshTokens.findNotExpiredForUpdate(token) ?: throw invalidRefreshToken()

        val accepted = when (session.status) {
            SessionStatus.ACTIVE -> true
            SessionStatus.ROTATED -> lab.isFaultOn(ShopFaults.REFRESH_REUSE)
            SessionStatus.LOGGED_OUT -> lab.isFaultOn(ShopFaults.LOGOUT_KEEPS_SESSION)
        }
        if (!accepted) throw invalidRefreshToken()
        if (session.status == SessionStatus.LOGGED_OUT) lab.recordAfterCommit(EvidenceType.ZOMBIE_SESSION)

        refreshTokens.close(token, SessionStatus.ROTATED)
        return issueTokens(session.userId)
    }

    fun logout(token: String) = refreshTokens.close(token, SessionStatus.LOGGED_OUT)

    private fun issueTokens(userId: UUID): TokenResponse {
        val ttl = properties.jwt.accessTtl
        val accessToken = accessTokens.issue(userId, ttl)

        val refreshToken = ByteArray(32).also(random::nextBytes)
            .let(Base64.getUrlEncoder().withoutPadding()::encodeToString)
        refreshTokens.insert(refreshToken, userId, properties.jwt.refreshTtl)

        return TokenResponse(accessToken, refreshToken, "Bearer", ttl.toSeconds())
    }

    private fun emailTaken() = conflict("EMAIL_TAKEN", "Этот email уже зарегистрирован")
    private fun invalidRefreshToken() = unauthorized("INVALID_REFRESH_TOKEN", "Refresh-токен недействителен")
}

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Авторизация")
class AuthController(private val service: AuthService) {

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    fun register(@Valid @RequestBody request: RegisterRequest) = UserResponse(service.register(request))

    @PostMapping("/login")
    fun login(@Valid @RequestBody request: LoginRequest) = service.login(request)

    @PostMapping("/refresh")
    fun refresh(@Valid @RequestBody request: RefreshRequest) = service.refresh(request.refreshToken!!)

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun logout(@Valid @RequestBody request: RefreshRequest) = service.logout(request.refreshToken!!)
}
