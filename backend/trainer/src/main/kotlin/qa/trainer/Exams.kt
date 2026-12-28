package qa.trainer

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.stereotype.Repository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import qa.lab.core.list
import qa.lab.core.one
import qa.lab.core.oneOrNull
import java.time.Duration
import java.time.OffsetDateTime
import kotlin.math.max

enum class ExamStatus {
    /** Первая часть: на стенде спрятаны дефекты. */
    HUNTING,

    /** Вторая часть: стенд исправен и ждёт автотесты. */
    TESTING,
    FINISHED,
    ABANDONED,
}

data class Exam(
    val id: Long,
    val status: ExamStatus,
    val faultIds: String,
    val startedAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
    val finishedAt: OffsetDateTime?,
) {
    fun isExpired(): Boolean = expiresAt.isBefore(OffsetDateTime.now())
}

data class ExamResult(
    val score: Int,
    val passed: Boolean,
    val huntScore: Int,
    val testScore: Int,
    /** Что было спрятано в первой части. */
    val faults: List<HuntFault>,
    /** Требования, названные нарушенными по ошибке. */
    val falseReports: List<String>,
    /** null, если до автотестов дело не дошло. */
    val testRun: TestRunView?,
)

data class ExamView(
    val id: Long,
    val status: ExamStatus,
    val hidden: Int,
    val reports: List<String>,
    val startedAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
    val finishedAt: OffsetDateTime?,
    /** Открывается только после завершения: во время экзамена не видно, какие ответы верны. */
    val result: ExamResult?,
)

@ConfigurationProperties("trainer.exam")
data class ExamProperties(val duration: Duration)

@Repository
class ExamRepository(private val jdbc: JdbcClient) {

    fun create(faultIds: Set<String>, duration: Duration): Long =
        jdbc.sql("INSERT INTO exams (fault_ids, expires_at) VALUES (:faults, now() + make_interval(secs => :seconds)) RETURNING id")
            .param("faults", faultIds.joinToString(",")).param("seconds", duration.toSeconds().toDouble()).one<Long>()

    fun find(id: Long): Exam? = jdbc.sql("SELECT * FROM exams WHERE id = :id").param("id", id).oneOrNull<Exam>()

    fun active(): Exam? = jdbc.sql("SELECT * FROM exams WHERE status IN ('HUNTING', 'TESTING')").oneOrNull<Exam>()

    fun recent(): List<Exam> = jdbc.sql("SELECT * FROM exams ORDER BY id DESC LIMIT 10").list<Exam>()

    fun startTesting(id: Long) {
        jdbc.sql("UPDATE exams SET status = 'TESTING' WHERE id = :id AND status = 'HUNTING'").param("id", id).update()
    }

    fun finish(id: Long) {
        jdbc.sql("UPDATE exams SET status = 'FINISHED', finished_at = now() WHERE id = :id AND status IN ('HUNTING', 'TESTING')")
            .param("id", id).update()
    }

    fun reports(id: Long): List<String> =
        jdbc.sql("SELECT requirement_id FROM exam_reports WHERE exam_id = :id ORDER BY requirement_id").param("id", id).list<String>()

    fun addReport(id: Long, requirementId: String) {
        jdbc.sql("INSERT INTO exam_reports (exam_id, requirement_id) VALUES (:id, :requirement) ON CONFLICT DO NOTHING")
            .param("id", id).param("requirement", requirementId).update()
    }

    fun removeReport(id: Long, requirementId: String) {
        jdbc.sql("DELETE FROM exam_reports WHERE exam_id = :id AND requirement_id = :requirement")
            .param("id", id).param("requirement", requirementId).update()
    }

    /** Последний прогон экзамена, который ещё идёт или дошёл до конца. */
    fun testRunId(id: Long): Long? =
        jdbc.sql("SELECT id FROM test_runs WHERE exam_id = :id AND status IN ('RUNNING', 'COMPLETED') ORDER BY id DESC LIMIT 1")
            .param("id", id).oneOrNull<Long>()
}

/**
 * Экзамен из двух частей с общим временем. В первой нужно найти спрятанные дефекты из пяти разных разделов,
 * во второй — показать, что ловят ваши автотесты. Правильность ответов видна только в конце.
 */
@Service
class ExamService(
    private val exams: ExamRepository,
    private val catalog: LabCatalog,
    private val lab: LabControl,
    private val runs: TestRunService,
    private val properties: ExamProperties,
) {
    @Transactional
    fun start(): ExamView {
        val faults = catalog.randomFaultIds(SECTIONS, perSection = 1).toSet()
        val id = exams.create(faults, properties.duration)
        lab.activate(LabMode.EXAM, id.toString(), faults)
        return view(id)
    }

    fun recent(): List<ExamView> = exams.recent().map(::toView)

    @Transactional
    fun report(id: Long, requirementId: String): ExamView {
        requireHunting(id)
        if (!catalog.hasRequirement(requirementId)) throw badRequest("Нет требования $requirementId")
        exams.addReport(id, requirementId)
        return view(id)
    }

    @Transactional
    fun withdraw(id: Long, requirementId: String): ExamView {
        requireHunting(id)
        exams.removeReport(id, requirementId)
        return view(id)
    }

    /** Сдаёт первую часть. Вернуться к ней нельзя: стенд становится исправным. */
    @Transactional
    fun finishHunt(id: Long): ExamView {
        requireHunting(id)
        exams.startTesting(id)
        lab.activate(LabMode.CLEAN)
        return view(id)
    }

    @Transactional
    fun finish(id: Long): ExamView {
        val exam = find(id)
        if (exam.status != ExamStatus.HUNTING && exam.status != ExamStatus.TESTING) throw conflict("Экзамен уже завершён")
        exams.finish(id)
        // Снимает и спрятанные дефекты, и незаконченный прогон
        lab.activate(LabMode.CLEAN)
        return view(id)
    }

    /** Прогон, начатый вовремя, доходит до конца: долгие тесты — не повод терять вторую часть. */
    @Transactional
    fun finishExpired() {
        val exam = exams.active()?.takeIf { it.isExpired() } ?: return
        val running = exams.testRunId(exam.id)?.let(runs::view)?.status == TestRunStatus.RUNNING
        if (!running) finish(exam.id)
    }

    private fun requireHunting(id: Long) {
        val exam = find(id)
        if (exam.status != ExamStatus.HUNTING) throw conflict("Первая часть экзамена уже завершена")
        if (exam.isExpired()) throw conflict("Время экзамена вышло")
    }

    private fun find(id: Long): Exam = exams.find(id) ?: throw notFound("Экзамен $id не найден")

    private fun view(id: Long) = toView(find(id))

    private fun toView(exam: Exam): ExamView {
        val reports = exams.reports(exam.id)
        val faults = exam.faultIds.toIds()
        return ExamView(
            exam.id, exam.status, faults.size, reports, exam.startedAt, exam.expiresAt, exam.finishedAt,
            if (exam.status == ExamStatus.FINISHED) result(exam, faults, reports) else null,
        )
    }

    private fun result(exam: Exam, faultIds: Set<String>, reports: List<String>): ExamResult {
        val faults = faultIds.map(catalog::fault).map { HuntFault(it, found = it.requirement in reports) }
        val falseReports = reports - faults.map { it.fault.requirement }.toSet()
        val testRun = exams.testRunId(exam.id)?.let(runs::view)

        val huntScore = max(0, faults.count { it.found } * POINTS_PER_FOUND - falseReports.size * PENALTY)
        val testScore = (testRun?.killed ?: 0) * POINTS_PER_KILLED
        val score = huntScore + testScore
        return ExamResult(score, score >= PASSING_SCORE, huntScore, testScore, faults, falseReports, testRun)
    }

    companion object {
        /** Разделов на стенде больше: какие попадутся, заранее не известно. */
        const val SECTIONS = 5

        /** Пять разделов по два дефекта и по 5 баллов дают 50, столько же стоит первая часть. */
        const val TESTS_PER_SECTION = 2
        private const val POINTS_PER_KILLED = 5
        private const val POINTS_PER_FOUND = 10
        private const val PENALTY = 5
        private const val PASSING_SCORE = 70
    }
}

@Component
class ExamClock(private val exams: ExamService) {

    @Scheduled(fixedDelay = 2000)
    fun check() = exams.finishExpired()
}

@RestController
@RequestMapping("/api/exams")
class ExamController(private val service: ExamService) {

    @GetMapping
    fun recent() = service.recent()

    @PostMapping
    fun start() = service.start()

    @PutMapping("/{id}/reports/{requirementId}")
    fun report(@PathVariable id: Long, @PathVariable requirementId: String) = service.report(id, requirementId)

    @DeleteMapping("/{id}/reports/{requirementId}")
    fun withdraw(@PathVariable id: Long, @PathVariable requirementId: String) = service.withdraw(id, requirementId)

    @PostMapping("/{id}/finish-hunt")
    fun finishHunt(@PathVariable id: Long) = service.finishHunt(id)

    @PostMapping("/{id}/finish")
    fun finish(@PathVariable id: Long) = service.finish(id)
}
