package qa.delivery

import org.apache.kafka.clients.producer.ProducerRecord
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.awaitility.Awaitility.await
import org.awaitility.core.ConditionTimeoutException
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.amqp.AmqpConnectException
import org.springframework.amqp.core.Message
import org.springframework.amqp.rabbit.core.RabbitTemplate
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.kafka.config.TopicBuilder
import org.springframework.kafka.core.KafkaAdmin
import org.springframework.kafka.core.KafkaTemplate
import org.testcontainers.containers.GenericContainer
import org.testcontainers.kafka.KafkaContainer
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.rabbitmq.RabbitMQContainer
import org.springframework.web.server.ResponseStatusException
import qa.lab.core.EvidenceType
import qa.lab.core.LabBus
import qa.lab.core.MessagingFaults
import qa.lab.core.ObservabilityFaults
import qa.lab.core.Rabbit
import qa.lab.core.RealtimeFaults
import qa.lab.core.ResilienceFaults
import qa.lab.core.Topics
import qa.lab.core.withCorrelation
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.time.Duration
import java.net.ConnectException
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import kotlin.system.measureTimeMillis

@TestConfiguration(proxyBeanMethods = false)
class TestInfrastructure {
    @Bean
    @ServiceConnection
    fun postgres() = PostgreSQLContainer("postgres:18-alpine")

    @Bean
    @ServiceConnection(name = "redis")
    fun redis(): GenericContainer<*> = GenericContainer("redis:8-alpine").withExposedPorts(6379)

    @Bean
    @ServiceConnection
    fun kafka() = KafkaContainer("apache/kafka-native:4.4.0")

    @Bean
    @ServiceConnection
    fun rabbit() = RabbitMQContainer("rabbitmq:4-management-alpine")

    /** На стенде эти топики создаёт магазин. */
    @Bean
    fun shopTopics() = KafkaAdmin.NewTopics(
        TopicBuilder.name(Topics.ORDERS).partitions(3).replicas(1).config("message.timestamp.type", "LogAppendTime").build(),
        TopicBuilder.name(Topics.DELIVERY_EVENTS).partitions(1).replicas(1).build(),
    )

    @Bean
    fun shop() = FakeShop()
}

class FakeShop {
    val completed = ConcurrentLinkedQueue<String>()
    val deadLetters = ConcurrentLinkedQueue<String>()

    @KafkaListener(topics = [Topics.DELIVERY_EVENTS], groupId = "fake-shop")
    fun onDelivery(value: String) { completed += value }

    @KafkaListener(topics = [Topics.ORDERS_DLT], groupId = "fake-shop-dlt")
    fun onDeadLetter(value: String) { deadLetters += value }
}

/** Осторожно, спойлеры: эталонные проверки сервиса доставки. */
@SpringBootTest(properties = ["delivery.retry-delay=200ms"])
@Import(TestInfrastructure::class)
class DeliveryTest {

    @Autowired lateinit var lab: LabBus
    @Autowired lateinit var reset: LabReset
    @Autowired lateinit var deliveries: DeliveryRepository
    @Autowired lateinit var notifications: NotificationRepository
    @Autowired lateinit var kafka: KafkaTemplate<String, String>
    @Autowired lateinit var rabbit: RabbitTemplate
    @Autowired lateinit var shop: FakeShop
    @Autowired lateinit var controller: DeliveryController
    @Autowired lateinit var courierApi: CourierController

    @Volatile private var rabbitIsDown = false

    private val json = jacksonObjectMapper()

    @BeforeEach
    fun cleanWorld() = newWorld()

    private fun newWorld(faults: Set<String> = emptySet()) {
        rabbitIsDown = false
        rabbit.setBeforePublishPostProcessors({ if (rabbitIsDown) throw AmqpConnectException(ConnectException("Нет связи")) else it })
        lab.setActiveFaults(emptySet())
        lab.startNewWorld()
        reset.reset()
        lab.drainEvidence()
        shop.completed.clear()
        shop.deadLetters.clear()
        lab.setActiveFaults(faults)
    }

    private val probes: Map<String, () -> Unit> = mapOf(
        MessagingFaults.NOTIFY_UNROUTABLE to {
            order("order.created", 1)
            order("order.cancelled", 2)
            awaitThat { assertThat(texts()).containsExactly("Заказ 77 отменён", "Заказ 77 принят. Сумма 100.50 ₽") }
        },
        MessagingFaults.NOTIFY_DUPLICATE to {
            repeat(2) { notify("n-1", "a@qa.local") }
            notify("n-2", "a@qa.local")
            awaitThat { assertThat(notifications.search("a@qa.local", null).map { it.notificationId }).contains("n-2") }
            assertThat(notifications.search("a@qa.local", null).map { it.notificationId }).containsExactly("n-2", "n-1")
        },
        MessagingFaults.NOTIFY_NO_DEAD_LETTER to {
            notify("n-3", "x@bounce.qa.local")
            val dead = receive(Rabbit.NOTIFICATIONS_DLQ)
            assertThat(dead.messageProperties.headers["error-code"]).isEqualTo("DELIVERY_FAILED")
        },
        MessagingFaults.STALE_EVENT to {
            order("order.created", 1)
            order("order.shipped", 4)
            order("order.paid", 2)
            marker()
            assertThat(deliveries.find(ORDER)!!.status).isEqualTo(DeliveryStatus.IN_TRANSIT)
        },
        MessagingFaults.DUPLICATE_TASK to {
            val id = UUID.randomUUID()
            repeat(2) { order("order.shipped", 4, id) }
            marker()
            receive(Rabbit.TASKS_QUEUE)
            assertThat(rabbit.receive(Rabbit.TASKS_QUEUE, 300)).isNull()
        },
        MessagingFaults.COURIER_TRUSTED to {
            order("order.paid", 2)
            marker()
            courier("""{"taskId":"${UUID.randomUUID()}","status":"DELIVERED","orderId":77}""")
            assertThat(receive(Rabbit.RESULTS_DLQ).messageProperties.headers["error-code"]).isEqualTo("UNKNOWN_TASK")
            assertThat(shop.completed).isEmpty()
        },
        RealtimeFaults.ADDRESS_TRUNCATED to {
            order("order.shipped", 4, address = LONG_ADDRESS)
            assertThat(json.readTree(receive(Rabbit.TASKS_QUEUE).body)["address"].stringValue()).isEqualTo(LONG_ADDRESS)
            assertThat(deliveries.find(ORDER)!!.address).isEqualTo(LONG_ADDRESS)
        },
        ResilienceFaults.TASK_LOST to {
            rabbitIsDown = true
            order("order.shipped", 4)
            Thread.sleep(700)
            rabbitIsDown = false
            assertThat(json.readTree(receive(Rabbit.TASKS_QUEUE).body)["orderId"].longValue()).isEqualTo(ORDER)
            awaitThat { assertThat(texts()).contains("Заказ 77 передан курьеру") }
        },
        ResilienceFaults.MISSING_DELIVERY to {
            assertThat(controller.get(3).body!!.status).isEqualTo(DeliveryStatus.IN_TRANSIT)
            assertThatThrownBy { controller.get(999_999) }.isInstanceOf(ResponseStatusException::class.java).hasMessageContaining("404")
        },
        ObservabilityFaults.SLOW_STEP to {
            controller.get(3)
            val times = List(3) { measureTimeMillis { assertThat(controller.get(3).body!!.ahead).isZero() } }
            assertThat(times.min()).isLessThan(300)
        },
    )

    @Test
    fun `у каждого дефекта доставки есть эталонная проверка`() {
        assertThat(probes.keys).isEqualTo(MessagingFaults.DELIVERY + RealtimeFaults.DELIVERY + ResilienceFaults.DELIVERY + ObservabilityFaults.DELIVERY)
    }

    @TestFactory
    fun `исправная версия проходит все проверки`() = probes.map { (fault, probe) ->
        DynamicTest.dynamicTest(fault) {
            newWorld()
            probe()
        }
    }

    @TestFactory
    fun `каждый дефект ловится своей проверкой и только ею`() = probes.keys.map { active ->
        DynamicTest.dynamicTest(active) {
            newWorld(setOf(active))
            assertThatThrownBy { probes.getValue(active)() }
                .isInstanceOfAny(AssertionError::class.java, ConditionTimeoutException::class.java)
            for ((other, probe) in probes) {
                if (other == active) continue
                newWorld(setOf(active))
                try {
                    probe()
                } catch (e: Throwable) {
                    throw AssertionError("Дефект $active сломал чужую проверку $other", e)
                }
            }
        }
    }

    @Test
    fun `курьер закрывает свою задачу`() {
        order("order.shipped", 4)
        val task = json.readTree(receive(Rabbit.TASKS_QUEUE).body)
        assertThat(task["orderId"].longValue()).isEqualTo(ORDER)
        assertThat(task["address"].stringValue()).isEqualTo("Москва")
        courier("""{"taskId":"${task["taskId"].stringValue()}","status":"DELIVERED"}""")
        awaitThat { assertThat(shop.completed).hasSize(1) }
        assertThat(json.readTree(shop.completed.first())["orderId"].longValue()).isEqualTo(ORDER)

        courier("""{"status":"DELIVERED"}""")
        assertThat(receive(Rabbit.RESULTS_DLQ).messageProperties.headers["error-code"]).isEqualTo("MALFORMED_MESSAGE")
    }

    @Test
    fun `об отправке приходят письмо и sms, а сбойный адрес получает письмо с третьей попытки`() {
        order("order.shipped", 4)
        awaitThat { assertThat(notifications.search(null, ORDER).map { it.channel }).containsExactlyInAnyOrder("email", "sms") }

        notify("n-4", "x@flaky.qa.local")
        awaitThat { assertThat(notifications.search("x@flaky.qa.local", null).single().attempts).isEqualTo(3) }

        rabbit.convertAndSend(Rabbit.NOTIFICATIONS, "email.test", "{broken")
        assertThat(receive(Rabbit.NOTIFICATIONS_DLQ).messageProperties.headers["error-code"]).isEqualTo("MALFORMED_MESSAGE")
    }

    @Test
    fun `нечитаемое событие уходит в DLT и не мешает следующим`() {
        kafka.send(Topics.ORDERS, "$ORDER", "{broken")
        kafka.send(Topics.ORDERS, "$ORDER", """{"eventId":"${UUID.randomUUID()}","eventType":"order.teleported","sequence":1,"order":{"id":1,"total":1,"address":"x","customerEmail":"x"}}""")
        order("order.created", 1)
        awaitThat { assertThat(shop.deadLetters).hasSize(2) }
        awaitThat { assertThat(deliveries.find(ORDER)).isNotNull() }
    }

    @Test
    fun `ответ курьера через HTTP — обычное сообщение, и проверяется оно так же`() {
        order("order.shipped", 4)
        val task = receive(Rabbit.TASKS_QUEUE)
        assertThat(controller.search(DeliveryStatus.IN_TRANSIT).map { it.orderId }).containsExactly(ORDER, 3L)
        assertThat(controller.search(null)).hasSize(4)

        courierApi.publish(CourierResultRequest(UUID.randomUUID(), "DELIVERED"))
        assertThat(receive(Rabbit.RESULTS_DLQ).messageProperties.headers["error-code"]).isEqualTo("UNKNOWN_TASK")
        assertThat(shop.completed).isEmpty()

        courierApi.publish(CourierResultRequest(UUID.fromString(json.readTree(task.body)["taskId"].stringValue()), "DELIVERED"))
        awaitThat { assertThat(shop.completed).hasSize(1) }

        rabbitIsDown = true
        assertThatThrownBy { courierApi.publish(CourierResultRequest(UUID.randomUUID(), "DELIVERED")) }.hasMessageContaining("503")
    }

    @Test
    @ExtendWith(OutputCaptureExtension::class)
    fun `номер действия проходит через RabbitMQ, повторы и недоставленные`(output: CapturedOutput) {
        order("order.shipped", 4, correlationId = "ship-1")
        val task = receive(Rabbit.TASKS_QUEUE)
        assertThat(task.messageProperties.headers["x-correlation-id"]).isEqualTo("ship-1")
        assertThat(json.readTree(task.body).propertyNames()).containsExactlyInAnyOrder("taskId", "orderId", "address")
        awaitThat {
            assertThat(output.out.lines().filter { "[ship-1]" in it }.joinToString("\n")).contains(
                "Kafka: получено order.shipped", "Статус доставки изменён order=77 null -> IN_TRANSIT",
                "RabbitMQ: отправлено в обменник courier ключ=task", "Уведомление отправлено channel=sms order=77",
            )
        }

        order("order.paid", 5, correlationId = "bounce-1", email = "x@bounce.qa.local")
        assertThat(receive(Rabbit.NOTIFICATIONS_DLQ).messageProperties.headers["x-correlation-id"]).isEqualTo("bounce-1")
    }

    @Test
    fun `дефекты оставляют следы`() {
        lab.setActiveFaults(setOf(MessagingFaults.STALE_EVENT, MessagingFaults.NOTIFY_NO_DEAD_LETTER))
        order("order.shipped", 4)
        order("order.paid", 2)
        marker()
        assertThat(lab.drainEvidence()).containsExactly(EvidenceType.DELIVERY_ROLLED_BACK)
        lab.setActiveFaults(setOf(RealtimeFaults.ADDRESS_TRUNCATED, MessagingFaults.NOTIFY_NO_DEAD_LETTER))
        order("order.shipped", 4, id = 78, address = LONG_ADDRESS)
        awaitThat { assertThat(lab.drainEvidence()).containsExactly(EvidenceType.ADDRESS_TRUNCATED) }
        notify("n-5", "x@bounce.qa.local")
        val evidence = mutableListOf<String>()
        awaitThat { evidence += lab.drainEvidence(); assertThat(evidence).containsExactly(EvidenceType.NOTIFICATION_LOST) }
    }

    // --- помощники ---

    private fun order(
        type: String, sequence: Int, eventId: UUID = UUID.randomUUID(), id: Long = ORDER, address: String = "Москва",
        correlationId: String? = null, email: String = "a@qa.local",
    ) {
        val event = mapOf(
            "eventId" to eventId, "eventType" to type, "sequence" to sequence, "schemaVersion" to 1,
            "order" to mapOf(
                "id" to id, "total" to "100.50".toBigDecimal(), "address" to address,
                "customerEmail" to email, "customerPhone" to "+79000000001",
            ),
        )
        // Один ключ — одна партиция: маркер гарантированно обрабатывается после проверяемых событий
        kafka.send(ProducerRecord(Topics.ORDERS, "$ORDER", json.writeValueAsString(event)).withCorrelation(correlationId)).get(5, TimeUnit.SECONDS)
    }

    private fun marker() {
        order("order.created", 1, id = 1000)
        awaitThat { assertThat(deliveries.find(1000)).isNotNull() }
    }

    private fun notify(id: String, recipient: String) {
        val body = mapOf("notificationId" to id, "channel" to "email", "recipient" to recipient, "text" to "Привет")
        rabbit.send(Rabbit.NOTIFICATIONS, "email.test", Message(json.writeValueAsBytes(body)))
    }

    private fun courier(body: String) = rabbit.send(Rabbit.COURIER, Rabbit.RESULT_KEY, Message(body.toByteArray()))

    private fun receive(queue: String): Message =
        rabbit.receive(queue, WAIT.toMillis()) ?: throw AssertionError("В очереди $queue ничего не появилось")

    private fun texts() = notifications.search(null, ORDER).map { it.text }

    private fun awaitThat(assertion: () -> Unit) = await().atMost(WAIT).ignoreExceptions().untilAsserted { assertion() }

    private companion object {
        const val ORDER = 77L
        val LONG_ADDRESS = "Санкт-Петербург, " + "длинная улица, ".repeat(12) + "дом 5, квартира 12"
        val WAIT: Duration = Duration.ofSeconds(4)
    }
}
