package qa.shop.warehouse

import io.grpc.Status
import io.grpc.stub.ServerCallStreamObserver
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import qa.lab.core.LabBus
import qa.lab.core.ProtocolFaults
import qa.polygon.warehouse.v1.Stock
import java.util.concurrent.ConcurrentHashMap

/**
 * Подписчики на остаток. Остаток меняют и REST, и поставки, и резервы, поэтому проще сравнивать значение
 * в базе с последним отправленным, чем собирать события отовсюду.
 */
@Component
class StockWatchers(private val reservations: Reservations, private val lab: LabBus) {

    /** Поток gRPC не потокобезопасен: отправка и закрытие идут под блокировкой подписчика. */
    private inner class Watcher(val sku: String, val withKey: Boolean, val stream: ServerCallStreamObserver<Stock>) {

        private var last: StockLevel? = null

        @Synchronized
        fun offer(level: StockLevel) {
            val previous = last
            if (level == previous || stream.isCancelled) return
            last = level
            val grown = previous != null && level.available > previous.available
            // Дефект: возврат товара в продажу подписчики не увидят
            if (grown && lab.isFaultOn(ProtocolFaults.WATCH_DECREASE_ONLY)) return
            stream.onNext(level.toMessage(withKey, lab))
        }

        @Synchronized
        fun fail(status: Status) {
            if (!stream.isCancelled) stream.onError(status.asRuntimeException())
        }
    }

    private val log = LoggerFactory.getLogger(javaClass)
    private val watchers: MutableSet<Watcher> = ConcurrentHashMap.newKeySet()

    fun add(sku: String, withKey: Boolean, stream: ServerCallStreamObserver<Stock>) {
        val current = reservations.stock(sku)
        val watcher = Watcher(sku, withKey, stream)
        stream.setOnCancelHandler { watchers -= watcher }
        watcher.offer(current)
        watchers += watcher
        // Клиент мог отключиться раньше, чем подписчик попал в список
        if (stream.isCancelled) watchers -= watcher
    }

    @Scheduled(fixedDelayString = "\${shop.warehouse.watch-interval}")
    fun poll() {
        for ((sku, group) in watchers.groupBy { it.sku }) {
            try {
                val level = reservations.stock(sku)
                group.forEach { it.offer(level) }
            } catch (e: Exception) {
                log.warn("Не удалось обновить остаток {}: {}", sku, e.message)
                close(group, Status.UNAVAILABLE.withDescription("Остаток $sku недоступен, подпишитесь снова"))
            }
        }
    }

    /** Новое занятие: старые подписчики не должны видеть чужие данные. */
    fun closeAll() = close(watchers.toList(), Status.UNAVAILABLE.withDescription("Стенд сброшен, подпишитесь снова"))

    private fun close(group: List<Watcher>, status: Status) = group.forEach {
        // Повторное закрытие потока — ошибка gRPC, поэтому закрывает тот, кто убрал подписчика из списка
        if (watchers.remove(it)) it.fail(status)
    }
}
