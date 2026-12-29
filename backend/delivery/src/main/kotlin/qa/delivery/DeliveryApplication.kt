package qa.delivery

import org.apache.kafka.common.config.TopicConfig
import org.springframework.amqp.core.Binding
import org.springframework.amqp.core.BindingBuilder
import org.springframework.amqp.core.Declarables
import org.springframework.amqp.core.DirectExchange
import org.springframework.amqp.core.Queue
import org.springframework.amqp.core.QueueBuilder
import org.springframework.amqp.core.TopicExchange
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.rabbitmq.autoconfigure.RabbitTemplateCustomizer
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.kafka.config.TopicBuilder
import org.springframework.kafka.core.KafkaAdmin
import org.springframework.kafka.listener.DefaultErrorHandler
import org.springframework.util.backoff.FixedBackOff
import qa.lab.core.LabBus
import qa.lab.core.LogCleaner
import qa.lab.core.Rabbit
import qa.lab.core.RequestLog
import qa.lab.core.TopicCleaner
import qa.lab.core.Topics
import qa.lab.core.WorldGuard
import qa.lab.core.withoutServiceCalls
import java.time.Duration

@SpringBootApplication
@ConfigurationPropertiesScan
class DeliveryApplication

@ConfigurationProperties("delivery")
data class DeliveryProperties(
    val labToken: String,
    /** Пауза перед повторной отправкой уведомления. */
    val retryDelay: Duration,
)

@Configuration
class InfrastructureConfig {

    @Bean
    fun labBus(redis: StringRedisTemplate) = LabBus(redis)

    @Bean
    fun logCleaner(@Value("\${logging.file.name:}") path: String) = LogCleaner(path)

    @Bean
    fun observationNoise() = withoutServiceCalls()

    @Bean
    fun requestLog() = FilterRegistrationBean(RequestLog()).apply { order = Ordered.HIGHEST_PRECEDENCE + 1 }

    @Bean
    fun worldGuard(jdbc: JdbcClient, bus: LabBus) = WorldGuard(jdbc, bus, "delivery")

    @Bean
    fun topicCleaner(admin: KafkaAdmin) = TopicCleaner(admin)

    @Bean
    fun deadLetterTopic() = TopicBuilder.name(Topics.ORDERS_DLT).partitions(1).replicas(1)
        .config(TopicConfig.MESSAGE_TIMESTAMP_TYPE_CONFIG, "LogAppendTime").build()

    /** Сюда попадают только временные сбои: испорченные события обработчик сам отправляет в DLT. */
    @Bean
    fun kafkaErrorHandler() = DefaultErrorHandler(FixedBackOff(500, FixedBackOff.UNLIMITED_ATTEMPTS))

    /**
     * Сообщения уходят только после фиксации транзакции в базе. Иначе быстрый курьер ответит раньше,
     * чем сервис сохранит его задачу, и честный ответ попадёт в недоставленные.
     */
    @Bean
    fun sendAfterCommit() = RabbitTemplateCustomizer { it.isChannelTransacted = true }

    /**
     * Уведомления: topic-обменник раскладывает сообщения по каналам. Неудачная отправка уходит в очередь
     * ожидания без потребителей: сообщение лежит там [DeliveryProperties.retryDelay] и само возвращается обратно.
     */
    @Bean
    fun notificationTopology(properties: DeliveryProperties): Declarables {
        val main = TopicExchange(Rabbit.NOTIFICATIONS)
        val retry = TopicExchange(Rabbit.RETRY_EXCHANGE)
        val email = Queue(Rabbit.EMAIL_QUEUE)
        val sms = Queue(Rabbit.SMS_QUEUE)
        val waiting = QueueBuilder.durable(Rabbit.RETRY_QUEUE)
            .ttl(properties.retryDelay.toMillis().toInt()).deadLetterExchange(Rabbit.NOTIFICATIONS).build()
        return Declarables(
            main, retry, email, sms, waiting, Queue(Rabbit.NOTIFICATIONS_DLQ),
            BindingBuilder.bind(email).to(main).with("email.#"),
            BindingBuilder.bind(sms).to(main).with("sms.#"),
            BindingBuilder.bind(waiting).to(retry).with("#"),
        )
    }

    /** Задачи курьерам никто внутри не читает: курьер — это вы. */
    @Bean
    fun courierTopology(): Declarables {
        val exchange = DirectExchange(Rabbit.COURIER)
        val tasks = Queue(Rabbit.TASKS_QUEUE)
        val results = Queue(Rabbit.RESULTS_QUEUE)
        val bindings: List<Binding> = listOf(
            BindingBuilder.bind(tasks).to(exchange).with(Rabbit.TASK_KEY),
            BindingBuilder.bind(results).to(exchange).with(Rabbit.RESULT_KEY),
        )
        return Declarables(listOf(exchange, tasks, results, Queue(Rabbit.RESULTS_DLQ)) + bindings)
    }
}

fun main(args: Array<String>) {
    runApplication<DeliveryApplication>(*args)
}
