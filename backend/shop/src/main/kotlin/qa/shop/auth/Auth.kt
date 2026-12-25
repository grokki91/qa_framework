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
import org.springframework.security.oauth2.jose.jws.MacAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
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
import qa.lab.core.ShopFaults
import qa.lab.core.oneOrNull
import qa.shop.common.conflict
import qa.shop.common.notFound
import qa.shop.common.sha256
import qa.shop.common.unauthorized
import qa.shop.config.ShopProperties
import qa.shop.config.recordAfterCommit
import qa.shop.users.User
import qa.shop.users.UserRepository
import qa.shop.users.UserResponse
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID

data class RegisterRequest(
    @field:NotBlank(message = "Укажите email")
    @field:Email(message = "Некорректный email")
    @field:Size(max = 200, message = "Email длиннее 200 символов")
    val email: String?,

    @field:NotNull(message = "Укажите пароль")
    @field:Pattern(
        regexp = "^(?=.*[A-Za-zА-Яа-яЁё])(?=.*[0-9]).{8,64}$",
        message = "Пароль — от 8 до 64 символов, минимум одна буква и одна цифра",
    )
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
}

@Service
class AuthService(
    private val users: UserRepository,
    private val refreshTokens: RefreshTokenRepository,
    private val passwords: PasswordEncoder,
    private val jwtEncoder: JwtEncoder,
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

    @Transactional
    fun login(request: LoginRequest): TokenResponse {
        val user = users.findByEmail(request.email!!)
        val passwordMatches = passwords.matches(request.password!!, user?.passwordHash ?: decoyHash)

        if (user == null && lab.isFaultOn(ShopFaults.LOGIN_ENUMERATION)) {
            throw notFound("USER_NOT_FOUND", "Пользователь с таким email не зарегистрирован")
        }
        if (user == null || !passwordMatches) {
            throw unauthorized("INVALID_CREDENTIALS", "Неверный email или пароль")
        }
        return issueTokens(user.id)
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
        val now = Instant.now()
        val ttl = properties.jwt.accessTtl
        val claims = JwtClaimsSet.builder()
            .issuer("qa-polygon").subject(userId.toString()).id(UUID.randomUUID().toString())
            .issuedAt(now).expiresAt(now.plus(ttl))
            .build()
        val header = JwsHeader.with(MacAlgorithm.HS256).build()
        val accessToken = jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).tokenValue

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
