package qa.delivery

import io.swagger.v3.oas.annotations.Hidden
import org.springframework.amqp.core.AmqpAdmin
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import qa.lab.core.LogCleaner
import qa.lab.core.Rabbit
import qa.lab.core.TopicCleaner
import qa.lab.core.Topics
import qa.lab.core.WorldGuard
import java.security.MessageDigest

@Service
class DeliveryData(private val jdbc: JdbcClient, private val guard: WorldGuard) {

    @Transactional
    fun clear() {
        guard.waitForHandlers()
        jdbc.sql("TRUNCATE deliveries, processed_events, notifications RESTART IDENTITY").update()
        seed()
    }

    /** Доставки готовых заказов магазина (см. DataSeeder). Первый запуск заполняет миграция V2. */
    private fun seed() {
        jdbc.sql(
            """
            INSERT INTO deliveries (order_id, status, address, last_sequence) VALUES
                (1, 'DELIVERED', 'Москва, ул. Тестовая, 1', 0),
                (2, 'PREPARING', 'Казань, ул. Соседская, 5, кв. 12', 0),
                (3, 'IN_TRANSIT', 'Москва, ул. Тестовая, 1', 0)
            """
        ).update()
    }
}

@Service
class LabReset(
    private val data: DeliveryData,
    private val rabbit: AmqpAdmin,
    private val topics: TopicCleaner,
    private val logs: LogCleaner,
) {

    fun reset() {
        data.clear()
        topics.purge(Topics.ORDERS_DLT)
        listOf(
            Rabbit.EMAIL_QUEUE, Rabbit.SMS_QUEUE, Rabbit.RETRY_QUEUE, Rabbit.NOTIFICATIONS_DLQ,
            Rabbit.TASKS_QUEUE, Rabbit.RESULTS_QUEUE, Rabbit.RESULTS_DLQ,
        ).forEach(rabbit::purgeQueue)
        logs.clear()
    }
}

/** Служебный вход тренажёра, как и в магазине. */
@RestController
@RequestMapping("/internal/lab")
@Hidden
class LabController(private val lab: LabReset, private val properties: DeliveryProperties) {

    @PostMapping("/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun reset(@RequestHeader("X-Lab-Token", required = false) token: String?) {
        val valid = token != null && MessageDigest.isEqual(token.toByteArray(), properties.labToken.toByteArray())
        if (!valid) throw ResponseStatusException(HttpStatus.NOT_FOUND, "Ресурс не найден")
        lab.reset()
    }
}
