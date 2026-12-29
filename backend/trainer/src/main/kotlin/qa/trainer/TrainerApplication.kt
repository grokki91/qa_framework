package qa.trainer

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.scheduling.annotation.EnableScheduling
import qa.lab.core.LabBus

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
class TrainerApplication

@ConfigurationProperties("trainer")
data class TrainerProperties(val labToken: String, val services: Services, val links: Links) {

    /** Адреса внутри сети Docker. */
    data class Services(val shop: String, val delivery: String, val toxiproxy: String)

    /** Адреса, по которым стенд доступен пользователю. */
    data class Links(
        val storefront: String,
        val shop: String,
        val delivery: String,
        val kafkaConsole: String,
        val rabbitConsole: String,
        val kafka: String,
        val rabbit: String,
        val grpc: String,
        val postgres: String,
        val toxiproxy: String,
        val prometheus: String,
        val grafana: String,
        val jaeger: String,
    )
}

@Configuration
class TrainerConfig {
    @Bean
    fun labBus(redis: StringRedisTemplate) = LabBus(redis)
}

fun main(args: Array<String>) {
    runApplication<TrainerApplication>(*args)
}
