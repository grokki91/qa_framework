package qa.shop.config

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Tag
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import qa.lab.core.EvidenceType
import qa.lab.core.LabBus
import qa.lab.core.ObservabilityFaults
import qa.lab.core.one
import qa.shop.users.User

/** Показатели магазина для Prometheus. Точка в имени становится подчёркиванием, к счётчикам добавляется `_total`. */
@Component
class ShopMetrics(private val registry: MeterRegistry, private val jdbc: JdbcClient, private val lab: LabBus) {

    init {
        Gauge.builder("shop.outbox.pending", this) { it.pendingEvents() }
            .description("События, которые ещё не ушли в Kafka").strongReference(true).register(registry)
        reset()
    }

    fun orderCreated(user: User) = afterCommit { countOrder(user) }

    /** Дефект: повтор с тем же ключом нового заказа не создаёт, но в счётчик попадает. */
    fun orderReplayed(user: User) {
        if (lab.isFaultOn(ObservabilityFaults.ORDER_COUNTED_TWICE)) countOrder(user)
    }

    fun paymentAccepted() = afterCommit { countPayment(PAID) }

    fun paymentDeclined() = countPayment(if (lab.isFaultOn(ObservabilityFaults.DECLINE_COUNTED_AS_PAID)) PAID else DECLINED)

    /** Новое занятие начинается с нулей. Счётчики есть сразу, а не после первого события: иначе график пуст. */
    @Synchronized
    fun reset() {
        registry.find(ORDERS).meters().forEach(registry::remove)
        registry.find(PAYMENTS).meters().forEach(registry::remove)
        registry.counter(ORDERS)
        registry.counter(PAYMENTS, RESULT, PAID)
        registry.counter(PAYMENTS, RESULT, DECLINED)
    }

    @Synchronized
    private fun countOrder(user: User) {
        // Дефект: у каждого покупателя свой временной ряд
        val tags = if (lab.isFaultOn(ObservabilityFaults.LABEL_PER_CUSTOMER)) listOf(Tag.of("customer", user.email)) else emptyList()
        // У метрики в Prometheus набор меток один, поэтому после переключения дефекта прежние ряды лишние
        registry.find(ORDERS).meters().filter { it.id.tags.size != tags.size }.forEach(registry::remove)
        registry.counter(ORDERS, tags).increment()
    }

    private fun countPayment(result: String) = registry.counter(PAYMENTS, RESULT, result).increment()

    private fun pendingEvents(): Double {
        if (!lab.isFaultOn(ObservabilityFaults.OUTBOX_GAUGE_STUCK)) return jdbc.sql("SELECT count(*) FROM outbox").one<Long>().toDouble()
        // Дефект: показатель всегда ноль, и оповещение по нему никогда не сработает
        val stuck = jdbc.sql("SELECT count(*) FROM outbox WHERE created_at < now() - interval '3 seconds'").one<Long>()
        if (stuck > 0) lab.recordEvidence(EvidenceType.BLIND_ALERT)
        return 0.0
    }

    private fun afterCommit(action: () -> Unit) {
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCommit() = action()
        })
    }

    private companion object {
        const val ORDERS = "shop.orders"
        const val PAYMENTS = "shop.payments"
        const val RESULT = "result"
        const val PAID = "paid"
        const val DECLINED = "declined"
    }
}
