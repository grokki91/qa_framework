package qa.shop.orders

import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.tags.Tag
import org.slf4j.LoggerFactory
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.stereotype.Component
import org.springframework.stereotype.Repository
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import qa.lab.core.LabBus
import qa.lab.core.RealtimeFaults
import qa.lab.core.list
import qa.shop.common.badRequest
import qa.shop.common.notFound
import qa.shop.config.Secured
import qa.shop.users.User
import java.time.Duration
import java.time.OffsetDateTime
import java.util.concurrent.ConcurrentHashMap

data class StatusChange(val id: Long, val orderId: Long, val status: OrderStatus, val note: String?, val createdAt: OffsetDateTime) {
    val isFinal: Boolean get() = status == OrderStatus.DELIVERED || status == OrderStatus.CANCELLED
}

/** Тело события SSE. */
data class StatusEvent(val orderId: Long, val status: OrderStatus, val note: String?, val at: OffsetDateTime) {
    constructor(c: StatusChange) : this(c.orderId, c.status, c.note, c.createdAt)
}

@Repository
class OrderHistory(private val jdbc: JdbcClient) {

    fun add(orderId: Long, status: OrderStatus, note: String? = null) {
        jdbc.sql("INSERT INTO order_history (order_id, status, note) VALUES (:order, :status, :note)")
            .param("order", orderId).param("status", status.name).param("note", note).update()
    }

    fun after(orderId: Long, id: Long): List<StatusChange> =
        jdbc.sql("SELECT * FROM order_history WHERE order_id = :order AND id > :id ORDER BY id")
            .param("order", orderId).param("id", id).list<StatusChange>()

    fun afterInAllOrders(id: Long): List<StatusChange> =
        jdbc.sql("SELECT * FROM order_history WHERE id > :id ORDER BY id").param("id", id).list<StatusChange>()
}

/**
 * Открытые потоки. Статус меняют и REST, и Kafka, поэтому источник один — таблица истории:
 * всё, что в неё попало, рано или поздно уйдёт подписчику, и ровно один раз.
 */
@Component
class OrderStreams(private val history: OrderHistory) {

    private inner class Subscriber(val orderId: Long, var lastId: Long) {

        val emitter = SseEmitter(0)
        private var sentAt = System.nanoTime()

        @Synchronized
        fun send(changes: List<StatusChange>) {
            for (change in changes) {
                emitter.send(SseEmitter.event().id("${change.id}").name("status").data(StatusEvent(change)))
                lastId = maxOf(lastId, change.id)
                sentAt = System.nanoTime()
            }
        }

        /** Пустой комментарий не даёт прокси закрыть тихое соединение и показывает, что клиент ушёл. */
        @Synchronized
        fun keepAlive() {
            if (System.nanoTime() - sentAt < HEARTBEAT.toNanos()) return
            emitter.send(SseEmitter.event().comment("keep-alive"))
            sentAt = System.nanoTime()
        }
    }

    private val log = LoggerFactory.getLogger(javaClass)
    private val subscribers: MutableSet<Subscriber> = ConcurrentHashMap.newKeySet()

    /** @param backlog что отправить сразу; после него подписчик получает только новое */
    fun open(orderId: Long, lastId: Long, backlog: List<StatusChange>): SseEmitter {
        val subscriber = Subscriber(orderId, lastId)
        val emitter = subscriber.emitter
        emitter.onCompletion { subscribers -= subscriber }
        emitter.onError { subscribers -= subscriber }
        subscriber.send(backlog)
        if (backlog.any { it.orderId == orderId && it.isFinal }) emitter.complete() else subscribers += subscriber
        log.info("Поток SSE открыт order={}, отправлено событий: {}", orderId, backlog.size)
        return emitter
    }

    @Scheduled(fixedDelayString = "\${shop.stream-interval}")
    fun poll() {
        for (subscriber in subscribers) {
            try {
                val changes = history.after(subscriber.orderId, subscriber.lastId)
                subscriber.send(changes)
                if (changes.any { it.isFinal }) close(subscriber) else subscriber.keepAlive()
            } catch (e: Exception) {
                log.debug("Поток заказа {} закрыт: {}", subscriber.orderId, e.message)
                close(subscriber)
            }
        }
    }

    fun closeAll() = subscribers.forEach(::close)

    private fun close(subscriber: Subscriber) {
        if (subscribers.remove(subscriber)) subscriber.emitter.complete()
    }

    private companion object {
        val HEARTBEAT: Duration = Duration.ofSeconds(15)
    }
}

@RestController
@RequestMapping("/api/v1/orders")
@Tag(name = "Заказы")
@Secured
class OrderStreamController(
    private val orders: OrderRepository,
    private val history: OrderHistory,
    private val streams: OrderStreams,
    private val lab: LabBus,
) {
    @GetMapping("/{id}/events")
    fun events(
        @AuthenticationPrincipal user: User,
        @PathVariable id: Long,
        @Parameter(description = "id последнего полученного события: сервер пришлёт всё, что было после него")
        @RequestHeader("Last-Event-ID", required = false) lastEventId: String?,
    ): ResponseEntity<SseEmitter> {
        orders.find(id)?.takeIf { it.userId == user.id } ?: throw notFound("ORDER_NOT_FOUND", "Заказ $id не найден")
        val resumeFrom = lastEventId?.let { it.toLongOrNull() ?: throw badRequest("VALIDATION_ERROR", "Last-Event-ID — это число") }

        val all = history.after(id, 0)
        val lastId = all.lastOrNull()?.id ?: 0
        val missed = all.filter { it.id > (resumeFrom ?: 0) }
        if (resumeFrom != null && missed.isEmpty() && all.lastOrNull()?.isFinal == true) {
            // Дефект: пустой поток сразу закрывается, и браузер подключается снова и снова
            if (lab.isFaultOn(RealtimeFaults.ENDLESS_RECONNECT)) return ResponseEntity.ok(SseEmitter().apply { complete() })
            return ResponseEntity.noContent().build()
        }
        val backlog = when {
            // Дефект: заголовок не учитывается, и всё пропущенное за время обрыва теряется
            resumeFrom == null || lab.isFaultOn(RealtimeFaults.REPLAY_LOST) -> all.takeLast(1)
            // Дефект: номера событий общие на все заказы, а условие на заказ забыто
            lab.isFaultOn(RealtimeFaults.REPLAY_FOREIGN) -> history.afterInAllOrders(resumeFrom)
            else -> missed
        }
        return stream(id, lastId, backlog)
    }

    private fun stream(orderId: Long, lastId: Long, backlog: List<StatusChange>): ResponseEntity<SseEmitter> =
        ResponseEntity.ok().header("Cache-Control", "no-store").body(streams.open(orderId, lastId, backlog))
}
