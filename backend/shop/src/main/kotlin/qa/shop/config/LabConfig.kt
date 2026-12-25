package qa.shop.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import qa.lab.core.LabBus

@Configuration
class LabConfig {

    @Bean
    fun labBus(redis: StringRedisTemplate) = LabBus(redis)
}

/** Отправляет след только после фиксации транзакции: откатившийся заказ не считается решением. */
fun LabBus.recordAfterCommit(type: String) {
    TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
        override fun afterCommit() = recordEvidence(type)
    })
}
