package qa.shop.warehouse

import io.grpc.Status
import io.grpc.StatusRuntimeException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import qa.lab.core.EvidenceType
import qa.lab.core.LabBus
import qa.lab.core.ProtocolFaults
import qa.lab.core.WorldGuard
import qa.lab.core.list
import qa.lab.core.one
import qa.lab.core.oneOrNull
import qa.shop.config.recordAfterCommit
import qa.shop.orders.StockRepository
import java.time.OffsetDateTime

enum class ReservationState { ACTIVE, RELEASED, EXPIRED }

data class StoredReservation(
    val reservationId: String,
    val productId: Long,
    val sku: String,
    val quantity: Int,
    val ttlSeconds: Int,
    val status: ReservationState,
    val expiresAt: OffsetDateTime,
)

data class StockLevel(val sku: String, val available: Int, val reserved: Int, val shelf: Long)

fun Status.because(description: String): StatusRuntimeException = withDescription(description).asRuntimeException()

/** Резервы склада. Отложенный товар сразу уходит из `products.stock`, поэтому его не продаст и REST API. */
@Service
class Reservations(
    private val jdbc: JdbcClient,
    private val stock: StockRepository,
    private val lab: LabBus,
    private val guard: WorldGuard,
) {
    private data class ProductRef(val id: Long, val name: String)

    fun stock(sku: String): StockLevel {
        if (sku.isBlank()) throw Status.INVALID_ARGUMENT.because("Укажите sku")
        return jdbc.sql(
            """
            SELECT p.sku, p.stock AS available, p.id AS shelf,
                   (SELECT coalesce(sum(r.quantity), 0)::int FROM reservations r WHERE r.product_id = p.id AND r.status = 'ACTIVE') AS reserved
              FROM products p WHERE p.sku = :sku AND p.active
            """
        ).param("sku", sku).oneOrNull<StockLevel>() ?: throw unknownSku(sku)
    }

    @Transactional
    fun reserve(id: String, sku: String, quantity: Int, ttlSeconds: Int): StoredReservation {
        guard.enter(null)
        requireId(id)
        if (quantity !in 1..MAX_QUANTITY) throw Status.INVALID_ARGUMENT.because("quantity — от 1 до $MAX_QUANTITY")
        val ttl = if (ttlSeconds == 0) DEFAULT_TTL else ttlSeconds
        if (ttl !in 1..MAX_TTL) throw Status.INVALID_ARGUMENT.because("ttl_seconds — от 1 до $MAX_TTL")
        val product = jdbc.sql("SELECT id, name FROM products WHERE sku = :sku AND active").param("sku", sku).oneOrNull<ProductRef>()
            ?: throw unknownSku(sku)

        val created = jdbc.sql(
            """
            INSERT INTO reservations (reservation_id, product_id, quantity, ttl_seconds, expires_at)
            VALUES (:id, :product, :quantity, :ttl, now() + make_interval(secs => :ttl))
            ON CONFLICT DO NOTHING
            """
        ).param("id", id).param("product", product.id).param("quantity", quantity).param("ttl", ttl).update() == 1
        val stored = checkNotNull(find(id))
        if (!created) {
            val same = stored.productId == product.id && stored.quantity == quantity && stored.ttlSeconds == ttl
            if (!same) throw Status.ALREADY_EXISTS.because("Резерв $id уже создан с другими параметрами")
            return stored
        }

        if (!stock.take(product.id, quantity)) {
            // Дефект: отказ выглядит как поломка сервера, и клиент будет повторять запрос
            val status = if (lab.isFaultOn(ProtocolFaults.WRONG_STATUS)) Status.INTERNAL else Status.FAILED_PRECONDITION
            throw status.because("Товара «${product.name}» не хватает на складе")
        }
        return stored
    }

    @Transactional
    fun release(id: String): StoredReservation {
        guard.enter(null)
        requireId(id)
        val reservation = find(id, "FOR UPDATE OF r") ?: throw Status.NOT_FOUND.because("Резерв $id не найден")
        if (reservation.status != ReservationState.ACTIVE) {
            if (lab.isFaultOn(ProtocolFaults.DOUBLE_RELEASE)) {
                // Дефект: товар возвращается ещё раз, хотя уже вернулся
                stock.putBack(reservation.productId, reservation.quantity)
                lab.recordAfterCommit(EvidenceType.STOCK_FROM_NOWHERE)
            }
            return reservation
        }
        close(reservation, ReservationState.RELEASED)
        return reservation.copy(status = ReservationState.RELEASED)
    }

    @Scheduled(fixedDelayString = "\${shop.warehouse.expire-interval}")
    @Transactional
    fun expire() {
        if (lab.isFaultOn(ProtocolFaults.RESERVE_NEVER_EXPIRES)) return
        guard.enter(null)
        jdbc.sql("$SELECT WHERE r.status = 'ACTIVE' AND r.expires_at <= now() ORDER BY r.product_id FOR UPDATE OF r SKIP LOCKED")
            .list<StoredReservation>()
            .forEach { close(it, ReservationState.EXPIRED) }
    }

    private fun close(reservation: StoredReservation, state: ReservationState) {
        jdbc.sql("UPDATE reservations SET status = :status WHERE reservation_id = :id")
            .param("status", state.name).param("id", reservation.reservationId).update()
        stock.putBack(reservation.productId, reservation.quantity)
    }

    private fun find(id: String, suffix: String = ""): StoredReservation? =
        jdbc.sql("$SELECT WHERE r.reservation_id = :id $suffix").param("id", id).oneOrNull<StoredReservation>()

    private fun requireId(id: String) {
        if (id.isBlank() || id.length > 64) throw Status.INVALID_ARGUMENT.because("reservation_id — от 1 до 64 символов")
    }

    private fun unknownSku(sku: String) = Status.NOT_FOUND.because("Нет товара с артикулом $sku")

    private companion object {
        const val SELECT = "SELECT r.*, p.sku FROM reservations r JOIN products p ON p.id = r.product_id"
        const val MAX_QUANTITY = 100
        const val DEFAULT_TTL = 900
        const val MAX_TTL = 3600
    }
}
