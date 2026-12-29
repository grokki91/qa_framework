package qa.trainer

import com.sun.net.httpserver.HttpServer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.DefaultApplicationArguments
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.web.server.ResponseStatusException
import org.testcontainers.containers.GenericContainer
import org.testcontainers.postgresql.PostgreSQLContainer
import qa.lab.core.AppFaults
import qa.lab.core.DatabaseFaults
import qa.lab.core.EvidenceType
import qa.lab.core.FlagName
import qa.lab.core.LabBus
import qa.lab.core.MessagingFaults
import qa.lab.core.ObservabilityFaults
import qa.lab.core.ProtocolFaults
import qa.lab.core.RealtimeFaults
import qa.lab.core.ResilienceFaults
import qa.lab.core.SecurityFaults
import qa.lab.core.ShopFaults
import qa.lab.core.StandConditions
import java.net.InetSocketAddress
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

@TestConfiguration(proxyBeanMethods = false)
class TestInfrastructure {
    @Bean
    @ServiceConnection
    fun postgres() = PostgreSQLContainer("postgres:18-alpine")

    @Bean
    @ServiceConnection(name = "redis")
    fun redis(): GenericContainer<*> = GenericContainer("redis:8-alpine").withExposedPorts(6379)
}

@SpringBootTest
@Import(TestInfrastructure::class)
class TrainerTest {

    @Autowired lateinit var bus: LabBus
    @Autowired lateinit var lab: LabControl
    @Autowired lateinit var catalog: LabCatalog
    @Autowired lateinit var challenges: ChallengeService
    @Autowired lateinit var evidence: EvidenceWatcher
    @Autowired lateinit var hunts: HuntService
    @Autowired lateinit var runs: TestRunService
    @Autowired lateinit var runner: RunnerController
    @Autowired lateinit var stand: StandController
    @Autowired lateinit var exams: ExamService
    @Autowired lateinit var jdbc: JdbcClient

    @BeforeEach
    fun reset() {
        lab.activate(LabMode.CLEAN)
        challenges.resetProgress()
        resets.set(0)
        repairs.set(0)
    }

    @Test
    fun `в каждом разделе есть задания всех типов, и ни одно не выдаёт решение заранее`() {
        assertThat(catalog.challenges.groupingBy { it.section }.eachCount())
            .isEqualTo(mapOf(Section.REST to 10, Section.MESSAGING to 8, Section.PROTOCOLS to 8, Section.REALTIME to 7, Section.MOBILE to 6, Section.RESILIENCE to 8, Section.SECURITY to 11, Section.DATABASE to 7, Section.OBSERVABILITY to 7, Section.FLAKY to 5))
        // В приложении прятать флаг негде: у раздела Android таких заданий нет
        // А нестабильные тесты проверяются только прогоном
        assertThat(catalog.challenges.filter { it.section == Section.FLAKY }).allMatch { it.check.type == CheckType.AUTOTEST && it.rehearsals.size > 1 }
        for (section in Section.entries - Section.MOBILE - Section.FLAKY) {
            assertThat(catalog.challenges.filter { it.section == section }.map { it.check.type }).contains(*CheckType.entries.toTypedArray())
        }
        catalog.challenges.forEach {
            val view = challenges.view(it.id)
            assertThat(view.breakdown).isNull()
            assertThat(view.hints).isEmpty()
        }
    }

    @Test
    fun `старт задания включает его дефект и сбрасывает данные`() {
        challenges.start("expired-coupon")

        assertThat(bus.activeFaults()).containsExactly(ShopFaults.EXPIRED_COUPON)
        assertThat(resets.get()).describedAs("магазин и доставка").isEqualTo(2)
        assertThat(stand.state().faultIds).describedAs("дефект не раскрывается").isNull()
        assertThat(challenges.view("expired-coupon").summary.status).isEqualTo(ChallengeStatus.IN_PROGRESS)
    }

    @Test
    fun `след засчитывает только активное задание`() {
        bus.recordEvidence(EvidenceType.ZOMBIE_SESSION)
        evidence.check()
        challenges.start("expired-coupon")
        bus.recordEvidence(EvidenceType.ZOMBIE_SESSION)
        evidence.check()
        assertThat(challenges.list()).noneMatch { it.status == ChallengeStatus.SOLVED }

        bus.recordEvidence(EvidenceType.EXPIRED_COUPON_ORDER)
        evidence.check()
        // След мог забрать и сам EvidenceWatcher по расписанию: тогда решение запишется чуть позже
        await().atMost(Duration.ofSeconds(5)).untilAsserted {
            assertThat(challenges.view("expired-coupon").summary.status).isEqualTo(ChallengeStatus.SOLVED)
        }
        val view = challenges.view("expired-coupon")
        assertThat(view.summary.score).isEqualTo(100)
        assertThat(view.breakdown!!.faults.map { it.id }).containsExactly(ShopFaults.EXPIRED_COUPON)
    }

    @Test
    fun `флаг виден магазину только во время своего задания`() {
        challenges.start("foreign-order")
        val flag = checkNotNull(bus.flag(FlagName.FOREIGN_ORDER))

        assertThat(challenges.answer("foreign-order", "QA{wrong}").correct).isFalse()
        assertThat(challenges.answer("foreign-order", " $flag ").correct).isTrue()
        lab.activate(LabMode.CLEAN)
        assertThat(bus.flag(FlagName.FOREIGN_ORDER)).isNull()
    }

    @Test
    fun `подсказки уменьшают награду, а отказ обнуляет`() {
        repeat(5) { challenges.revealHint("lost-product") }
        assertThat(challenges.view("lost-product").hints).hasSize(3)
        assertThat(challenges.answer("lost-product", "bk-2005").correct).isTrue()
        assertThat(challenges.view("lost-product").summary.score).isEqualTo(40)

        challenges.giveUp("talkative-error")
        assertThat(challenges.view("talkative-error").breakdown).isNotNull()
        challenges.answer("talkative-error", lab.flag(FlagName.ERROR_LEAK))
        assertThat(challenges.view("talkative-error").summary.score).isZero()
    }

    @Test
    fun `охота засчитывает нарушенные требования и завершается сама`() {
        val hunt = hunts.start(3)
        val active = bus.activeFaults()
        assertThat(active).hasSize(3)
        assertThat(hunt.faults).isNull()

        val violated = active.map { catalog.fault(it).requirement }
        val innocent = catalog.requirements.flatMap { it.items }.first { it.id !in violated }.id
        assertThat(hunts.report(hunt.id, innocent).falseReports).isEqualTo(1)
        assertThatThrownBy { hunts.report(hunt.id, innocent) }.isInstanceOf(ResponseStatusException::class.java)

        val last = violated.map { hunts.report(hunt.id, it) }.last()
        assertThat(last.status).isEqualTo(HuntStatus.FINISHED)
        assertThat(last.faults).hasSize(3).allMatch { it.found }
        assertThat(bus.activeFaults()).isEmpty()
    }

    @Test
    fun `прогон проверяет все дефекты и раскрывает только пойманные`() {
        val started = runs.start(null)
        val standFaults = catalog.faults.count { it.section != Section.MOBILE }
        val sensitive = setOf(ShopFaults.FOREIGN_ORDER, ShopFaults.PRICE_BOUNDARY)
        drive(started.id) { active -> if (active.any { it in sensitive }) 1 else 0 }

        val view = runs.view(started.id)
        assertThat(started.steps).isEqualTo(standFaults + 2)
        assertThat(view.status).isEqualTo(TestRunStatus.COMPLETED)
        assertThat(view.killed).isEqualTo(2)
        assertThat(view.variants.mapNotNull { it.fault?.id }).containsExactlyInAnyOrderElementsOf(sensitive)
        assertThat(runner.report(started.id)).contains("Поймано дефектов: 2 из $standFaults", "Выжили")
        assertThat(lab.current().mode).isEqualTo(LabMode.CLEAN)
    }

    @Test
    fun `тесты, которые падают на исправной версии, не засчитываются`() {
        val alwaysRed = runs.start("lost-kopeck")
        drive(alwaysRed.id) { 1 }
        assertThat(runs.view(alwaysRed.id).status).isEqualTo(TestRunStatus.INVALID)

        var calls = 0
        val flaky = runs.start("lost-kopeck")
        drive(flaky.id) { if (++calls == 1) 0 else 1 }
        assertThat(runs.view(flaky.id).status).isEqualTo(TestRunStatus.INVALID)
        assertThat(challenges.view("lost-kopeck").summary.status).isNotEqualTo(ChallengeStatus.SOLVED)
    }

    @Test
    fun `задание на автотест решается пойманным дефектом`() {
        val blind = runs.start("lost-kopeck")
        drive(blind.id) { 0 }
        assertThat(challenges.view("lost-kopeck").summary.status).isNotEqualTo(ChallengeStatus.SOLVED)

        val good = runs.start("lost-kopeck")
        drive(good.id) { active -> active.size }
        assertThat(challenges.view("lost-kopeck").summary.status).isEqualTo(ChallengeStatus.SOLVED)
    }

    @Test
    fun `прогон и охоту можно ограничить разделом`() {
        assertThat(runs.start(null, Section.MESSAGING).steps).isEqualTo(MessagingFaults.ALL.size + 2)
        assertThat(runs.start(null, Section.PROTOCOLS).steps).isEqualTo(ProtocolFaults.ALL.size + 2)
        assertThat(runs.start(null, Section.REALTIME).steps).isEqualTo(RealtimeFaults.ALL.size + 2)
        assertThat(runs.start(null, Section.RESILIENCE).steps).isEqualTo(ResilienceFaults.ALL.size + 2)
        assertThat(runs.start(null, Section.SECURITY).steps).isEqualTo(SecurityFaults.ALL.size + 2)
        assertThat(runs.start(null, Section.DATABASE).steps).isEqualTo(DatabaseFaults.ALL.size + 2)
        assertThat(runs.start(null, Section.OBSERVABILITY).steps).isEqualTo(ObservabilityFaults.ALL.size + 2)
        assertThatThrownBy { runs.start(null, Section.FLAKY) }.isInstanceOf(ResponseStatusException::class.java)
        assertThatThrownBy { hunts.start(1, Section.FLAKY) }.isInstanceOf(ResponseStatusException::class.java)
        assertThat(runs.start(null, Section.MOBILE).steps).isEqualTo(AppFaults.ALL.size + 2)
        repeat(5) {
            hunts.start(5, Section.MESSAGING)
            assertThat(MessagingFaults.ALL).containsAll(bus.activeFaults())
        }
    }

    @Test
    fun `нестабильный тест проверяется в разных условиях, а дефект — в обычных`() {
        val slow = StandConditions.SLOW_EVENTS
        val seen = mutableListOf<Pair<Boolean, Boolean>>()
        val fixed = runs.start("sleepy-test")
        val labels = drive(fixed.id) { active -> seen += bus.isConditionOn(slow) to active.isNotEmpty(); active.size }
        assertThat(seen).containsExactly(false to false, true to false, false to false, true to false, false to true, false to false)
        assertThat(labels.first()).isEqualTo("Исправная версия, прогон 1")
        assertThat(labels.takeLast(2)).containsExactly("Вариант 1", "Исправная версия, прогон 5")
        assertThat(challenges.view("sleepy-test").summary.status).isEqualTo(ChallengeStatus.SOLVED)

        val asleep = runs.start("sleepy-test")
        drive(asleep.id) { if (bus.isConditionOn(slow)) 1 else 0 }
        assertThat(runs.view(asleep.id).status).isEqualTo(TestRunStatus.INVALID)
        assertThat(runs.view(asleep.id).message).contains("при повторе")
        assertThat(bus.isConditionOn(slow)).isFalse()
    }

    @Test
    fun `новый режим прерывает прогон`() {
        val run = runs.start(null)
        runs.next(run.id)
        challenges.start("lost-product")

        assertThat(runs.view(run.id).status).isEqualTo(TestRunStatus.ABORTED)
        assertThatThrownBy { runs.next(run.id) }.isInstanceOf(ResponseStatusException::class.java)
        assertThat(bus.activeFaults()).containsExactly(ShopFaults.PAGINATION_GAP)
    }

    @Test
    fun `состояние восстанавливается после перезапуска`() {
        challenges.start("foreign-order")
        val flag = bus.flag(FlagName.FOREIGN_ORDER)
        bus.setActiveFaults(emptySet())
        bus.setFlags(emptyMap())

        lab.run(DefaultApplicationArguments())

        assertThat(bus.activeFaults()).containsExactly(ShopFaults.FOREIGN_ORDER)
        assertThat(bus.flag(FlagName.FOREIGN_ORDER)).isEqualTo(flag)
    }

    @Test
    fun `свободный режим не трогает данные`() {
        val view = stand.selectFaults(FaultSelection(setOf(ShopFaults.STOCK_RACE)))
        assertThat(view.mode).isEqualTo(LabMode.FREE)
        assertThat(view.faultIds).containsExactly(ShopFaults.STOCK_RACE)
        assertThat(resets.get()).isZero()
        assertThatThrownBy { stand.selectFaults(FaultSelection(setOf("nope"))) }.isInstanceOf(ResponseStatusException::class.java)
    }

    @Test
    fun `если стенд недоступен, режим не меняется`() {
        challenges.start("foreign-order")
        standIsDown = true
        try {
            assertThatThrownBy { hunts.start(2) }.isInstanceOf(ResponseStatusException::class.java)
        } finally {
            standIsDown = false
        }

        assertThat(lab.current().mode).isEqualTo(LabMode.CHALLENGE)
        assertThat(bus.activeFaults()).containsExactly(ShopFaults.FOREIGN_ORDER)
        assertThat(bus.flag(FlagName.FOREIGN_ORDER)).isNotNull()
        assertThat(hunts.recent()).noneMatch { it.status == HuntStatus.ACTIVE }
    }

    @Test
    fun `сброс чинит связи, а нарушенные связи видны в состоянии стенда`() {
        stand.resetData()
        assertThat(repairs.get()).isEqualTo(1)
        assertThat(stand.state().brokenLinks).containsExactly("delivery", "rabbitmq")
    }

    @Test
    fun `экзамен считает обе части и до конца не раскрывает ответы`() {
        val exam = exams.start()
        val hidden = bus.activeFaults().map(catalog::fault)
        assertThat(hidden.map { it.section }).hasSize(5).doesNotHaveDuplicates().doesNotContain(Section.MOBILE)
        assertThat(exam.result).isNull()
        assertThat(stand.state().faultIds).isNull()
        assertThatThrownBy { runs.startExam() }.isInstanceOf(ResponseStatusException::class.java)

        val (missed, found) = hidden.partition { it == hidden.first() }
        val innocent = catalog.requirements.flatMap { it.items }.map { it.id } - hidden.map { it.requirement }.toSet()
        found.forEach { exams.report(exam.id, it.requirement) }
        innocent.take(2).forEach { exams.report(exam.id, it) }
        assertThat(exams.withdraw(exam.id, innocent[1]).reports).hasSize(5)

        assertThat(exams.finishHunt(exam.id).status).isEqualTo(ExamStatus.TESTING)
        assertThat(bus.activeFaults()).isEmpty()
        assertThatThrownBy { exams.report(exam.id, innocent[1]) }.isInstanceOf(ResponseStatusException::class.java)

        // Тесты, упавшие на исправной версии, экзамен не заканчивают
        drive(runs.startExam().id) { 1 }
        assertThat(exams.recent().first().status).isEqualTo(ExamStatus.TESTING)

        val run = runs.startExam()
        assertThat(run.steps).isEqualTo(12)
        val tested = mutableListOf<Section>()
        drive(run.id) { active ->
            tested += active.map { catalog.fault(it).section }
            if (tested.lastOrNull() == tested.firstOrNull()) 0 else active.size
        }
        assertThat(tested.groupingBy { it }.eachCount().values).describedAs("по два из пяти разделов").containsExactly(2, 2, 2, 2, 2)
        assertThat(tested).doesNotContain(Section.MOBILE)

        val finished = exams.recent().first()
        assertThat(finished.status).isEqualTo(ExamStatus.FINISHED)
        val result = checkNotNull(finished.result)
        assertThat(result.huntScore).describedAs("4 найдено, 1 мимо").isEqualTo(35)
        assertThat(result.testScore).describedAs("8 из 10 поймано").isEqualTo(40)
        assertThat(result.passed).isTrue()
        assertThat(result.faults.filterNot { it.found }.map { it.fault }).isEqualTo(missed)
        assertThat(result.falseReports).containsExactly(innocent[0])
    }

    @Test
    fun `другое занятие прерывает экзамен в любой части`() {
        exams.start()
        lab.activate(LabMode.CLEAN)
        assertThat(exams.recent().first().status).isEqualTo(ExamStatus.ABANDONED)

        exams.finishHunt(exams.start().id)
        runs.start(null)
        assertThat(exams.recent().first().status).isEqualTo(ExamStatus.ABANDONED)

        exams.start()
        exams.start()
        assertThat(exams.recent().take(2).map { it.status }).containsExactly(ExamStatus.HUNTING, ExamStatus.ABANDONED)
    }

    @Test
    fun `по истечении времени экзамен заканчивается, но начатый прогон доходит до конца`() {
        val first = exams.start()
        expire(first.id)
        // Завершить может и сам ExamClock по расписанию
        await().atMost(Duration.ofSeconds(5)).untilAsserted {
            assertThat(exams.recent().first().status).isEqualTo(ExamStatus.FINISHED)
            assertThat(bus.activeFaults()).isEmpty()
        }
        assertThat(exams.recent().first().result!!.score).isZero()

        val second = exams.start()
        exams.finishHunt(second.id)
        val run = runs.startExam()
        expire(second.id)
        exams.finishExpired()
        assertThat(exams.recent().first().status).isEqualTo(ExamStatus.TESTING)
        drive(run.id) { it.size }
        assertThat(exams.recent().first().result!!.testScore).isEqualTo(50)
    }

    private fun expire(examId: Long) {
        jdbc.sql("UPDATE exams SET expires_at = now() - interval '1 second' WHERE id = :id").param("id", examId).update()
    }

    /** @return названия вариантов по порядку */
    private fun drive(runId: Long, exitCode: (Set<String>) -> Int): List<String> =
        generateSequence { runner.next(runId).takeIf { it != "DONE" } }
            .map { step -> step.substringAfterLast('|').also { runs.recordResult(runId, exitCode(bus.activeFaults())) } }
            .toList()

    companion object {
        private val resets = AtomicInteger()
        private val repairs = AtomicInteger()

        @Volatile
        private var standIsDown = false

        /** Вместо магазина и доставки — заглушка, которая считает сбросы данных. */
        private val services: HttpServer = HttpServer.create(InetSocketAddress("localhost", 0), 0).apply {
            createContext("/reset") {
                repairs.incrementAndGet()
                it.sendResponseHeaders(204, -1)
                it.close()
            }
            createContext("/proxies") {
                val body = """{"kafka": {"name": "kafka", "enabled": true, "toxics": []},
                    "rabbitmq": {"name": "rabbitmq", "enabled": true, "toxics": [{"type": "latency"}]},
                    "delivery": {"name": "delivery", "enabled": false, "listen": "x", "toxics": []}}""".toByteArray()
                it.responseHeaders.add("Content-Type", "application/json")
                it.sendResponseHeaders(200, body.size.toLong())
                it.responseBody.write(body)
                it.close()
            }
            createContext("/internal/lab/reset") {
                resets.incrementAndGet()
                it.sendResponseHeaders(if (standIsDown) 503 else 204, -1)
                it.close()
            }
            start()
        }

        @JvmStatic
        @DynamicPropertySource
        fun serviceUrls(registry: DynamicPropertyRegistry) {
            registry.add("trainer.services.shop") { "http://localhost:${services.address.port}" }
            registry.add("trainer.services.toxiproxy") { "http://localhost:${services.address.port}" }
            registry.add("trainer.services.delivery") { "http://localhost:${services.address.port}" }
        }
    }
}
