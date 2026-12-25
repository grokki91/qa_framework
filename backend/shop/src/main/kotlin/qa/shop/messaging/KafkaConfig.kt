package qa.shop.messaging

import org.apache.kafka.common.config.TopicConfig
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.kafka.annotation.EnableKafka
import org.springframework.kafka.config.TopicBuilder
import org.springframework.kafka.core.KafkaAdmin
import org.springframework.kafka.listener.DefaultErrorHandler
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.util.backoff.FixedBackOff
import qa.lab.core.LabBus
import qa.lab.core.TopicCleaner
import qa.lab.core.Topics
import qa.lab.core.WorldGuard

@Configuration
@EnableKafka
@EnableScheduling
class KafkaConfig {

    @Bean
    fun topics() = KafkaAdmin.NewTopics(
        topic(Topics.ORDERS, partitions = 3),
        topic(Topics.SUPPLIES, partitions = 1),
        topic(Topics.SUPPLIES_DLT, partitions = 1),
        topic(Topics.DELIVERY_EVENTS, partitions = 1),
    )

    /** Время проставляет брокер: часы на компьютере отправителя могут врать. */
    private fun topic(name: String, partitions: Int) =
        TopicBuilder.name(name).partitions(partitions).replicas(1)
            .config(TopicConfig.MESSAGE_TIMESTAMP_TYPE_CONFIG, "LogAppendTime").build()

    /**
     * Ожидаемые ошибки обработчики разбирают сами и отправляют в DLT. Сюда попадают только сбои,
     * которые проходят со временем, например недоступная база: сообщение нельзя терять, поэтому повторяем до успеха.
     */
    @Bean
    fun kafkaErrorHandler() = DefaultErrorHandler(FixedBackOff(RETRY_INTERVAL_MS, FixedBackOff.UNLIMITED_ATTEMPTS))

    @Bean
    fun topicCleaner(admin: KafkaAdmin) = TopicCleaner(admin)

    @Bean
    fun worldGuard(jdbc: JdbcClient, bus: LabBus) = WorldGuard(jdbc, bus, "shop")

    private companion object {
        const val RETRY_INTERVAL_MS = 500L
    }
}
