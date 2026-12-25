package qa.lab.core

import org.springframework.jdbc.core.simple.JdbcClient

/**
 * Не даёт сообщениям из прошлого занятия испортить новое.
 *
 * Сброс чистит таблицы, но сообщение могло уже быть прочитано из брокера. Поэтому каждый обработчик
 * держит разделяемую блокировку до конца транзакции, а сброс ждёт исключительную. После сброса
 * старые сообщения узнаются по времени и пропускаются.
 */
class WorldGuard(private val jdbc: JdbcClient, private val bus: LabBus, service: String) {

    private val lockKey = service.hashCode().toLong()

    /** Вызывать в начале транзакции. @return false, если сообщение отправлено до начала занятия */
    fun enter(sentAt: Long?): Boolean {
        jdbc.sql("SELECT pg_advisory_xact_lock_shared(:key)").param("key", lockKey).query { _, _ -> 0 }.list()
        val startedAt = bus.worldStartedAt() ?: return true
        return sentAt == null || sentAt >= startedAt
    }

    fun waitForHandlers() {
        jdbc.sql("SELECT pg_advisory_xact_lock(:key)").param("key", lockKey).query { _, _ -> 0 }.list()
    }
}
