package qa.shop

import org.junit.jupiter.api.BeforeEach
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.crypto.password.PasswordEncoder
import org.testcontainers.containers.GenericContainer
import org.testcontainers.kafka.KafkaContainer
import org.testcontainers.postgresql.PostgreSQLContainer
import qa.lab.core.LabBus
import qa.shop.lab.DataSeeder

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

    /** Дешёвый bcrypt: в тестах сотни входов, стойкость хэша здесь не проверяется. */
    @Bean
    @Primary
    fun fastPasswordEncoder(): PasswordEncoder = BCryptPasswordEncoder(4)
}

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    // Файл лога задан здесь, а не там, где он нужен: логирование настраивает первый контекст, следующие его не меняют
    properties = ["logging.file.name=build/shop-test.log", "shop.lab.idempotency-fault-ttl=200ms", "shop.lab.race-window=100ms", "shop.outbox.interval=50ms", "spring.grpc.server.port=0", "shop.chat-auth-timeout=1s", "shop.internal-port=0"],
)
@Import(TestInfrastructure::class)
abstract class ShopTestBase {

    @Autowired lateinit var lab: LabBus
    @Autowired lateinit var seeder: DataSeeder
    @LocalServerPort var port: Int = 0

    val api by lazy { Api("http://localhost:$port") }

    @BeforeEach
    fun cleanWorld() {
        lab.setActiveFaults(emptySet())
        lab.setFlags(emptyMap())
        lab.drainEvidence()
        lab.startNewWorld()
        seeder.reset()
    }
}
