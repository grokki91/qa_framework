package qa.shop.chat

import com.fasterxml.jackson.annotation.JsonInclude
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import qa.lab.core.EvidenceType
import qa.lab.core.LabBus
import qa.lab.core.RealtimeFaults
import qa.lab.core.list
import qa.lab.core.one
import qa.lab.core.oneOrNull
import qa.shop.common.badRequest
import qa.shop.common.notFound
import qa.shop.config.recordAfterCommit
import qa.shop.orders.OrderRepository
import qa.shop.users.Role
import qa.shop.users.User
import java.time.OffsetDateTime

/** Всё, что может прислать клиент. Какие поля нужны, зависит от [type]. */
data class ChatCommand(
    val type: String?,
    val token: String? = null,
    val orderId: Long? = null,
    val after: Long? = null,
    val clientId: String? = null,
    val text: String? = null,
    val role: String? = null,
)

data class ChatMessage(
    val id: Long, val orderId: Long, val author: String, val role: Role, val clientId: String, val text: String, val createdAt: OffsetDateTime,
)

/** Всё, что присылает сервер. Пустые поля в JSON не попадают. */
@JsonInclude(JsonInclude.Include.NON_NULL)
data class ChatReply(
    val type: String,
    val orderId: Long? = null,
    val name: String? = null,
    val message: ChatMessage? = null,
    val messages: List<ChatMessage>? = null,
    val code: String? = null,
    val detail: String? = null,
)

data class Posted(val message: ChatMessage, val repeated: Boolean)

@Service
class ChatService(private val jdbc: JdbcClient, private val orders: OrderRepository, private val lab: LabBus) {

    @Transactional(readOnly = true)
    fun history(user: User, orderId: Long, after: Long): List<ChatMessage> {
        requireAccess(user, orderId)
        return jdbc.sql("SELECT * FROM chat_messages WHERE order_id = :order AND id > :after ORDER BY id")
            .param("order", orderId).param("after", after).list<ChatMessage>()
    }

    @Transactional
    fun post(user: User, orderId: Long, clientId: String?, text: String?, claimedRole: String?): Posted {
        if (clientId.isNullOrBlank() || clientId.length > 64) throw badRequest("VALIDATION_ERROR", "clientId — от 1 до 64 символов")
        if (text.isNullOrBlank() || text.length > MAX_TEXT) throw badRequest("VALIDATION_ERROR", "text — от 1 до $MAX_TEXT символов")
        // Блокировка заказа выстраивает сообщения чата в очередь: повтор не проскочит, а порядок id совпадёт с порядком записи
        orders.findForUpdate(orderId)
        requireAccess(user, orderId)

        val previous = jdbc.sql("SELECT * FROM chat_messages WHERE order_id = :order AND user_id = :user AND client_id = :client ORDER BY id LIMIT 1")
            .param("order", orderId).param("user", user.id).param("client", clientId).oneOrNull<ChatMessage>()
        if (previous != null && !lab.isFaultOn(RealtimeFaults.CHAT_DUPLICATE)) return Posted(previous, repeated = true)

        val role = roleOf(user, claimedRole)
        val message = jdbc.sql(
            """
            INSERT INTO chat_messages (order_id, user_id, author, role, client_id, text)
            VALUES (:order, :user, :author, :role, :client, :text) RETURNING *
            """
        )
            .param("order", orderId).param("user", user.id).param("author", user.name).param("role", role.name)
            .param("client", clientId).param("text", text)
            .one<ChatMessage>()
        return Posted(message, repeated = false)
    }

    private fun roleOf(user: User, claimed: String?): Role {
        // Дефект: сервер верит роли из сообщения
        val role = Role.entries.find { it.name == claimed }?.takeIf { lab.isFaultOn(RealtimeFaults.CHAT_ROLE_TRUSTED) } ?: return user.role
        if (role != Role.CUSTOMER && !user.isStaff) lab.recordAfterCommit(EvidenceType.FAKE_SUPPORT)
        return role
    }

    private fun requireAccess(user: User, orderId: Long) {
        orders.find(orderId)?.takeIf { it.userId == user.id || user.isStaff } ?: throw notFound("ORDER_NOT_FOUND", "Заказ $orderId не найден")
    }

    private companion object {
        const val MAX_TEXT = 500
    }
}
