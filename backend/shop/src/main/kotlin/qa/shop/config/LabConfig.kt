package qa.shop.config

import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import qa.lab.core.LabBus
import qa.lab.core.RequestLog

@Configuration
class LabConfig {

    @Bean
    fun labBus(redis: StringRedisTemplate) = LabBus(redis)

    /** Раньше фильтров безопасности: отказ 401 тоже должен попасть в лог. */
    @Bean
    fun requestLog() = FilterRegistrationBean(RequestLog()).apply { order = Ordered.HIGHEST_PRECEDENCE + 1 }
}

/** Отправляет след только после фиксации транзакции: откатившийся заказ не считается решением. */
fun LabBus.recordAfterCommit(type: String) {
    TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
        override fun afterCommit() = recordEvidence(type)
    })
}
