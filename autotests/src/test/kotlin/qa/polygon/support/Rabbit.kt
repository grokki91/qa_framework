package qa.polygon.support

import com.rabbitmq.client.AMQP
import com.rabbitmq.client.Channel
import com.rabbitmq.client.ConnectionFactory

/** Доступ к RabbitMQ. Адрес можно поменять переменными окружения RABBIT_HOST и RABBIT_PORT. */
object Rabbit {

    private val connection by lazy {
        ConnectionFactory().apply {
            host = System.getenv("RABBIT_HOST") ?: "localhost"
            port = System.getenv("RABBIT_PORT")?.toInt() ?: 5672
            username = "qa"
            password = "qa"
        }.newConnection()
    }

    fun publish(exchange: String, routingKey: String, body: String) = channel {
        val properties = AMQP.BasicProperties.Builder().contentType("application/json").build()
        it.basicPublish(exchange, routingKey, properties, body.toByteArray())
    }

    /** Забирает одно сообщение из очереди или возвращает null, если она пуста. */
    fun take(queue: String): String? = channel { it.basicGet(queue, true)?.body?.decodeToString() }

    private fun <T> channel(action: (Channel) -> T): T = connection.createChannel().use(action)
}
