package qa.shop.chat

import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.config.annotation.EnableWebSocket
import org.springframework.web.socket.config.annotation.WebSocketConfigurer
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator
import org.springframework.web.socket.handler.TextWebSocketHandler
import qa.lab.core.Correlation
import qa.lab.core.LabBus
import qa.lab.core.RealtimeFaults
import qa.shop.auth.TokenUsers
import qa.shop.common.ApiException
import qa.shop.common.badRequest
import qa.shop.config.ShopProperties
import qa.shop.users.User
import tools.jackson.core.JacksonException
import tools.jackson.databind.ObjectMapper
import java.util.concurrent.ConcurrentHashMap

@Configuration
@EnableWebSocket
class ChatConfig(private val chat: ChatSocket) : WebSocketConfigurer {

    /** Чужой сайт не опасен: вход идёт по токену в первом сообщении, а не по cookie. */
    override fun registerWebSocketHandlers(registry: WebSocketHandlerRegistry) {
        registry.addHandler(chat, "/chat").setAllowedOriginPatterns("*")
    }
}

/** Чат покупателя с поддержкой. У каждого заказа своя комната. */
@Component
class ChatSocket(
    private val service: ChatService,
    private val tokens: TokenUsers,
    private val mapper: ObjectMapper,
    private val lab: LabBus,
    private val properties: ShopProperties,
) : TextWebSocketHandler() {

    private inner class Client(private val session: WebSocketSession) {

        /** Один номер на всё соединение: в самих сообщениях чата места для него нет. */
        val correlationId = Correlation.acceptedOrNew(session.handshakeHeaders.getFirst(Correlation.HTTP_HEADER))

        val openedAt: Long = System.nanoTime()
        /** Заказ → последнее сообщение, которое клиент получил при входе. */
        val rooms = ConcurrentHashMap<Long, Long>()

        @Volatile
        var user: User? = null

        fun send(reply: ChatReply) {
            try {
                if (session.isOpen) session.sendMessage(TextMessage(mapper.writeValueAsString(reply)))
            } catch (e: Exception) {
                log.debug("Сообщение чата не доставлено: {}", e.message)
            }
        }

        fun close(status: CloseStatus) {
            runCatching { session.close(status) }
        }
    }

    private val log = LoggerFactory.getLogger(javaClass)
    private val clients = ConcurrentHashMap<String, Client>()

    /** Вход в комнату и рассылка идут по очереди: так сообщение придёт ровно один раз и по порядку. */
    private val delivery = Any()

    override fun afterConnectionEstablished(session: WebSocketSession) {
        // Писать в соединение могут несколько потоков сразу
        clients[session.id] = Client(ConcurrentWebSocketSessionDecorator(session, SEND_LIMIT_MS, BUFFER_LIMIT))
    }

    override fun afterConnectionClosed(session: WebSocketSession, status: CloseStatus) {
        clients.remove(session.id)
    }

    override fun handleTextMessage(session: WebSocketSession, message: TextMessage) {
        val client = clients[session.id] ?: return
        Correlation.with(client.correlationId) { answer(client, message) }
    }

    private fun answer(client: Client, message: TextMessage) {
        try {
            handle(client, parse(message.payload))
        } catch (e: ApiException) {
            client.send(ChatReply("error", code = e.code, detail = e.message))
            // Дефект: любая ошибка рвёт соединение, и клиент теряет подписку
            if (client.user != null && lab.isFaultOn(RealtimeFaults.CHAT_ERROR_CLOSES)) client.close(CloseStatus.SERVER_ERROR)
        } catch (e: Exception) {
            log.error("Unexpected error", e)
            client.send(ChatReply("error", code = "INTERNAL_ERROR", detail = "Внутренняя ошибка сервера"))
        }
    }

    private fun parse(payload: String): ChatCommand = try {
        mapper.readValue(payload, ChatCommand::class.java)
    } catch (_: JacksonException) {
        throw badRequest("MALFORMED_MESSAGE", "Сообщение не читается: проверьте JSON и типы полей")
    }

    private fun handle(client: Client, command: ChatCommand) {
        val user = client.user
        when {
            command.type == "auth" -> authenticate(client, command.token.orEmpty())
            user == null -> client.close(UNAUTHORIZED)
            command.type == "join" -> {
                val orderId = command.requireOrder()
                synchronized(delivery) {
                    val history = service.history(user, orderId, command.after ?: 0)
                    client.rooms[orderId] = history.lastOrNull()?.id ?: 0
                    client.send(ChatReply("joined", orderId, messages = history))
                    log.info("Чат: вход order={} user={}, сообщений: {}", orderId, user.id, history.size)
                }
            }
            command.type == "message" -> {
                val orderId = command.requireOrder()
                if (!client.rooms.containsKey(orderId)) throw badRequest("NOT_JOINED", "Сначала войдите в чат заказа $orderId")
                synchronized(delivery) {
                    val posted = service.post(user, orderId, command.clientId, command.text, command.role)
                    log.info("Чат: сообщение order={} message={} user={}", orderId, posted.message.id, user.id)
                    if (posted.repeated) client.send(ChatReply("message", message = posted.message)) else broadcast(posted.message)
                }
            }
            else -> throw badRequest("UNKNOWN_TYPE", "type — auth, join или message")
        }
    }

    private fun authenticate(client: Client, token: String) {
        val user = tokens.find(token) ?: return client.close(UNAUTHORIZED)
        client.user = user
        client.send(ChatReply("ready", name = user.name))
    }

    private fun broadcast(message: ChatMessage) {
        // Дефект: сообщение получают все, кто открыл хоть какой-нибудь чат
        val leak = lab.isFaultOn(RealtimeFaults.CHAT_LEAK)
        val reply = ChatReply("message", message = message)
        clients.values
            .filter { client -> client.rooms[message.orderId]?.let { it < message.id } ?: (leak && client.rooms.isNotEmpty()) }
            .forEach { it.send(reply) }
    }

    @Scheduled(fixedDelay = 200)
    fun dropSilent() {
        val limit = properties.chatAuthTimeout.toNanos()
        clients.values.filter { it.user == null && System.nanoTime() - it.openedAt > limit }.forEach { it.close(UNAUTHORIZED) }
    }

    fun closeAll() = clients.values.forEach { it.close(CloseStatus.SERVICE_RESTARTED) }

    private fun ChatCommand.requireOrder(): Long = orderId ?: throw badRequest("VALIDATION_ERROR", "Укажите orderId")

    private companion object {
        val UNAUTHORIZED = CloseStatus(4401, "Unauthorized")
        const val SEND_LIMIT_MS = 5_000
        const val BUFFER_LIMIT = 512 * 1024
    }
}
