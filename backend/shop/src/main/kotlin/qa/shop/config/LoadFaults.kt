package qa.shop.config

import org.springframework.stereotype.Component
import qa.lab.core.EvidenceType
import qa.lab.core.LabBus
import qa.lab.core.ResilienceFaults
import qa.shop.users.User
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger

/**
 * Дефекты, которые видны только под нагрузкой. Задержки заданы явно, а не созданы лишней работой:
 * разница с исправной версией одинаково велика на любом компьютере.
 */
@Component
class LoadFaults(private val lab: LabBus) {

    private val desks = Semaphore(PRODUCT_DESKS, true)
    private val searches = AtomicInteger()

    @Volatile
    private var lastUser: User? = null

    /** Дефект: карточки товаров обслуживают всего несколько «окон», остальные запросы стоят в очереди. */
    fun queueForProduct() {
        if (!lab.isFaultOn(ResilienceFaults.PRODUCT_QUEUE)) return
        desks.acquire()
        try {
            Thread.sleep(PRODUCT_WORK_MS)
        } finally {
            desks.release()
        }
    }

    /** Дефект: журнал поиска растёт с каждым запросом, и каждый следующий просматривает его целиком. */
    fun slowDown() {
        if (!lab.isFaultOn(ResilienceFaults.SLOWS_DOWN)) return
        Thread.sleep(searches.incrementAndGet().coerceAtMost(MAX_SLOWDOWN_MS).toLong())
    }

    /** Дефект: пользователь лежит в общем поле, и соседний запрос успевает его подменить. */
    fun currentUser(user: User): User {
        if (!lab.isFaultOn(ResilienceFaults.MIXED_USERS)) return user
        lastUser = user
        Thread.sleep(MIX_WINDOW_MS)
        return checkNotNull(lastUser).also { if (it.id != user.id) lab.recordEvidence(EvidenceType.MIXED_USERS) }
    }

    fun reset() = searches.set(0)

    private companion object {
        const val PRODUCT_DESKS = 3
        const val PRODUCT_WORK_MS = 100L
        const val MAX_SLOWDOWN_MS = 1000
        const val MIX_WINDOW_MS = 30L
    }
}
