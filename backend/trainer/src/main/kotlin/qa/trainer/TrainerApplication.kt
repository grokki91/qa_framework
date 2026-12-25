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
data class TrainerProperties(val shop: Shop) {
    data class Shop(val url: String, val publicUrl: String, val labToken: String)
}

@Configuration
class TrainerConfig {
    @Bean
    fun labBus(redis: StringRedisTemplate) = LabBus(redis)
}

fun main(args: Array<String>) {
    runApplication<TrainerApplication>(*args)
}
