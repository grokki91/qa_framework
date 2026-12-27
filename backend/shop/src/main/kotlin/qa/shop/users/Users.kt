package qa.shop.users

import com.fasterxml.jackson.annotation.JsonIgnore
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.stereotype.Repository
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import qa.lab.core.LabBus
import qa.lab.core.ShopFaults
import qa.lab.core.oneOrNull
import qa.shop.auth.AuthService
import qa.shop.auth.PASSWORD_MESSAGE
import qa.shop.auth.PASSWORD_RULE
import qa.shop.common.badRequest
import qa.shop.config.LoadFaults
import qa.shop.config.Secured
import java.time.OffsetDateTime
import java.util.UUID

enum class Role { CUSTOMER, SUPPORT, ADMIN }

data class User(
    val id: UUID,
    val email: String,
    @get:JsonIgnore val passwordHash: String,
    val name: String,
    val phone: String?,
    val role: Role,
    @get:JsonIgnore val roleSelfAssigned: Boolean,
    val createdAt: OffsetDateTime,
) {
    @get:JsonIgnore
    val isStaff: Boolean get() = role != Role.CUSTOMER
}

data class UserResponse(
    val id: UUID,
    val email: String,
    val name: String,
    val phone: String?,
    val role: Role,
    val createdAt: OffsetDateTime,
) {
    constructor(user: User) : this(user.id, user.email, user.name, user.phone, user.role, user.createdAt)
}

@Repository
class UserRepository(private val jdbc: JdbcClient) {

    fun findById(id: UUID): User? =
        jdbc.sql("SELECT * FROM users WHERE id = :id").param("id", id).oneOrNull<User>()

    /** Точное совпадение важнее совпадения без учёта регистра. */
    fun findByEmail(email: String): User? =
        jdbc.sql("SELECT * FROM users WHERE lower(email) = lower(:email) ORDER BY (email = :email) DESC LIMIT 1")
            .param("email", email).oneOrNull<User>()

    fun insert(id: UUID, email: String, passwordHash: String, name: String, role: Role = Role.CUSTOMER, phone: String? = null) {
        jdbc.sql(
            """
            INSERT INTO users (id, email, password_hash, name, role, phone)
            VALUES (:id, :email, :hash, :name, :role, :phone)
            """
        )
            .param("id", id).param("email", email).param("hash", passwordHash)
            .param("name", name).param("role", role.name).param("phone", phone)
            .update()
    }

    fun updateProfile(id: UUID, name: String?, phone: String?) {
        jdbc.sql("UPDATE users SET name = coalesce(:name, name), phone = coalesce(:phone, phone) WHERE id = :id")
            .param("name", name).param("phone", phone).param("id", id).update()
    }

    fun updatePassword(id: UUID, passwordHash: String) {
        jdbc.sql("UPDATE users SET password_hash = :hash WHERE id = :id").param("hash", passwordHash).param("id", id).update()
    }

    fun assignOwnRole(id: UUID, role: Role) {
        jdbc.sql("UPDATE users SET role = :role, role_self_assigned = TRUE WHERE id = :id")
            .param("role", role.name).param("id", id).update()
    }
}

data class UpdateProfileRequest(
    @field:Size(min = 1, max = 100, message = "Имя должно быть от 1 до 100 символов")
    val name: String? = null,
    @field:Pattern(regexp = "^\\+?[0-9]{10,15}$", message = "Телефон — от 10 до 15 цифр, можно с плюсом")
    val phone: String? = null,
    @field:Schema(hidden = true)
    val role: String? = null,
)

data class ChangePasswordRequest(
    @field:NotBlank(message = "Укажите текущий пароль")
    val currentPassword: String?,
    @field:NotNull(message = "Укажите новый пароль")
    @field:Pattern(regexp = PASSWORD_RULE, message = PASSWORD_MESSAGE)
    val newPassword: String?,
)

@Service
class UserService(private val users: UserRepository, private val lab: LabBus) {

    fun updateProfile(user: User, request: UpdateProfileRequest): User {
        users.updateProfile(user.id, request.name, request.phone)

        // Исправная версия берёт из запроса только имя и телефон
        if (request.role != null && lab.isFaultOn(ShopFaults.MASS_ASSIGNMENT)) {
            val role = Role.entries.find { it.name == request.role } ?: throw badRequest("VALIDATION_ERROR", "Неизвестная роль")
            users.assignOwnRole(user.id, role)
        }
        return checkNotNull(users.findById(user.id))
    }
}

@RestController
@RequestMapping("/api/v1/users/me")
@Tag(name = "Профиль")
@Secured
class UserController(private val service: UserService, private val auth: AuthService, private val load: LoadFaults) {

    @GetMapping
    fun me(@AuthenticationPrincipal user: User) = UserResponse(load.currentUser(user))

    @PatchMapping
    fun update(@AuthenticationPrincipal user: User, @Valid @RequestBody request: UpdateProfileRequest) =
        UserResponse(service.updateProfile(user, request))

    @PostMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun changePassword(@AuthenticationPrincipal user: User, @Valid @RequestBody request: ChangePasswordRequest) =
        auth.changePassword(user, request.currentPassword!!, request.newPassword!!)
}
