package qa.trainer

import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import qa.lab.core.list
import qa.lab.core.one
import qa.lab.core.oneOrNull
import java.security.SecureRandom
import java.time.Duration
import java.time.OffsetDateTime

enum class TestRunStatus { RUNNING, COMPLETED, INVALID, ABORTED }

data class TestRunVariant(
    val label: String,
    val baseline: Boolean,
    val area: String?,
    /** null — ещё не проверяли. */
    val testsFailed: Boolean?,
    val seconds: Long?,
    /** Описание открывается, когда дефект пойман. Выжившие остаются загадкой, видна только область. */
    val fault: Fault?,
)

data class TestRunView(
    val id: Long,
    val challengeId: String?,
    val examId: Long?,
    val status: TestRunStatus,
    val message: String,
    val killed: Int,
    val total: Int,
    val variants: List<TestRunVariant>,
    val startedAt: OffsetDateTime,
    val finishedAt: OffsetDateTime?,
)

/**
 * Проверка чужих автотестов: одни и те же тесты запускаются на исправной версии и на версиях с дефектами.
 *
 * Исправная версия идёт первой и последней. Первый раз отсекает тесты, которые падают всегда,
 * второй — тесты, которые портят себе данные или срабатывают через раз.
 */
@Service
class TestRunService(
    private val jdbc: JdbcClient,
    private val catalog: LabCatalog,
    private val lab: LabControl,
    private val challenges: ChallengeService,
    private val exams: ExamRepository,
) {
    private data class RunRow(
        val id: Long, val challengeId: String?, val examId: Long?, val status: TestRunStatus,
        val startedAt: OffsetDateTime, val finishedAt: OffsetDateTime?,
    )

    private data class StepRow(
        val position: Int, val faultId: String?, val conditions: String, val exitCode: Int?,
        val startedAt: OffsetDateTime?, val finishedAt: OffsetDateTime?,
    )

    data class Started(val id: Long, val steps: Int)
    data class NextStep(val position: Int, val total: Int, val label: String)

    @Transactional
    fun start(challengeId: String?, section: Section? = null): Started {
        val challenge = challengeId?.let(challenges::find)
        val faultIds = if (challenge == null) {
            catalog.faultIds(section).shuffled(SecureRandom()).ifEmpty { throw badRequest("В разделе $section нет своих дефектов, запускайте его задания по одному") }
        } else {
            if (challenge.check.type != CheckType.AUTOTEST) throw badRequest("Задание $challengeId проверяется не автотестами")
            challenge.faults.toList()
        }
        return start(faultIds, challengeId, examId = null, challenge?.rehearsals ?: listOf(emptySet()))
    }

    /** Вторая часть экзамена: по два дефекта из пяти случайных разделов. */
    @Transactional
    fun startExam(): Started {
        val exam = exams.active() ?: throw conflict("Экзамен не идёт. Начните его на странице «Экзамен»")
        if (exam.status == ExamStatus.HUNTING) throw conflict("Сначала завершите первую часть экзамена, охоту")
        if (exam.isExpired()) throw conflict("Время экзамена вышло")
        return start(catalog.randomFaultIds(ExamService.SECTIONS, ExamService.TESTS_PER_SECTION).shuffled(SecureRandom()), challengeId = null, exam.id)
    }

    private data class Plan(val faultId: String?, val conditions: Set<String> = emptySet())

    private fun start(
        faultIds: List<String>, challengeId: String?, examId: Long?, rehearsals: List<Set<String>> = listOf(emptySet()),
    ): Started {
        val steps = rehearsals.map { Plan(null, it) } + faultIds.map { Plan(it) } + Plan(null)
        val id = jdbc.sql("INSERT INTO test_runs (challenge_id, exam_id) VALUES (:challenge, :exam) RETURNING id")
            .param("challenge", challengeId).param("exam", examId).one<Long>()
        steps.forEachIndexed { index, step ->
            jdbc.sql("INSERT INTO test_run_steps (run_id, position, fault_id, conditions) VALUES (:run, :position, :fault, :conditions)")
                .param("run", id).param("position", index + 1).param("fault", step.faultId)
                .param("conditions", step.conditions.joinToString(",")).update()
        }
        lab.activate(LabMode.TEST_RUN, id.toString())
        return Started(id, steps.size)
    }

    /** Готовит стенд к следующему варианту. @return null, если прогон закончен */
    fun next(id: Long): NextStep? {
        val run = find(id)
        if (run.status == TestRunStatus.ABORTED) throw conflict("Прогон прерван: стенд занят другим режимом")
        if (run.status != TestRunStatus.RUNNING) return null

        val steps = steps(id)
        val step = steps.firstOrNull { it.exitCode == null } ?: return null
        lab.activate(LabMode.TEST_RUN, id.toString(), setOfNotNull(step.faultId), conditions = step.conditions.toIds())
        jdbc.sql("UPDATE test_run_steps SET started_at = now() WHERE run_id = :id AND position = :position")
            .param("id", id).param("position", step.position).update()
        return NextStep(step.position, steps.size, label(step, steps))
    }

    @Transactional
    fun recordResult(id: Long, exitCode: Int) {
        if (find(id).status != TestRunStatus.RUNNING) throw conflict("Прогон уже завершён")
        val step = steps(id).firstOrNull { it.exitCode == null && it.startedAt != null }
            ?: throw conflict("Сначала запросите следующий вариант")
        jdbc.sql("UPDATE test_run_steps SET exit_code = :code, finished_at = now() WHERE run_id = :id AND position = :position")
            .param("code", exitCode).param("id", id).param("position", step.position).update()

        val steps = steps(id)
        when {
            steps.any { it.faultId == null && it.failed() } -> finish(id, TestRunStatus.INVALID)
            steps.all { it.exitCode != null } -> {
                finish(id, TestRunStatus.COMPLETED)
                val (_, challengeId, examId) = find(id)
                if (examId != null) exams.finish(examId)
                if (challengeId != null && steps.all { it.faultId == null || it.failed() }) challenges.markSolved(challengeId)
            }
        }
    }

    @Transactional
    fun abort(id: Long) {
        if (find(id).status == TestRunStatus.RUNNING) finish(id, TestRunStatus.ABORTED)
    }

    fun recent(): List<TestRunView> =
        jdbc.sql("SELECT * FROM test_runs ORDER BY id DESC LIMIT 10").list<RunRow>().map(::toView)

    fun view(id: Long): TestRunView = toView(find(id))

    private fun finish(id: Long, status: TestRunStatus) {
        jdbc.sql("UPDATE test_runs SET status = :status, finished_at = now() WHERE id = :id")
            .param("status", status.name).param("id", id).update()
        lab.activate(LabMode.CLEAN)
    }

    private fun toView(run: RunRow): TestRunView {
        val steps = steps(run.id)
        val mutants = steps.filter { it.faultId != null }
        val variants = steps.map { step ->
            val fault = step.faultId?.let(catalog::fault)
            val checked = step.exitCode != null
            TestRunVariant(
                label(step, steps), fault == null, fault?.area?.takeIf { checked }, step.failed().takeIf { checked },
                if (step.startedAt != null && step.finishedAt != null) Duration.between(step.startedAt, step.finishedAt).toSeconds() else null,
                fault.takeIf { step.failed() },
            )
        }
        return TestRunView(
            run.id, run.challengeId, run.examId, run.status, message(run.status, steps), mutants.count { it.failed() }, mutants.size,
            variants, run.startedAt, run.finishedAt,
        )
    }

    private fun message(status: TestRunStatus, steps: List<StepRow>): String = when (status) {
        TestRunStatus.RUNNING -> "Прогон идёт"
        TestRunStatus.ABORTED -> "Прогон прерван"
        TestRunStatus.INVALID ->
            if (steps.first().failed()) "Тесты падают на исправной версии. Сначала сделайте их зелёными"
            else "Тесты упали при повторе на исправной версии. Похоже, они нестабильны или зависят от старых данных"
        TestRunStatus.COMPLETED -> {
            val mutants = steps.filter { it.faultId != null }
            val killed = mutants.count { it.failed() }
            if (killed == mutants.size) "Пойманы все дефекты: $killed из ${mutants.size}" else "Поймано дефектов: $killed из ${mutants.size}"
        }
    }

    /** TestLab узнаёт исправную версию по первому слову. */
    private fun label(step: StepRow, steps: List<StepRow>): String {
        val number = steps.count { (it.faultId == null) == (step.faultId == null) && it.position <= step.position }
        return when {
            step.faultId != null -> "Вариант $number"
            steps.count { it.faultId == null } > USUAL_BASELINES -> "Исправная версия, прогон $number"
            else -> "Исправная версия"
        }
    }

    private fun StepRow.failed() = exitCode != null && exitCode != 0

    private fun find(id: Long): RunRow =
        jdbc.sql("SELECT * FROM test_runs WHERE id = :id").param("id", id).oneOrNull<RunRow>() ?: throw notFound("Прогон $id не найден")

    private fun steps(id: Long): List<StepRow> =
        jdbc.sql("SELECT position, fault_id, conditions, exit_code, started_at, finished_at FROM test_run_steps WHERE run_id = :id ORDER BY position")
            .param("id", id).list<StepRow>()

    private companion object {
        /** Первый и последний прогон. Больше бывает только у заданий с репетициями. */
        const val USUAL_BASELINES = 2
    }
}

@RestController
@RequestMapping("/api/test-runs")
class TestRunController(private val service: TestRunService) {

    @GetMapping
    fun recent() = service.recent()

    @GetMapping("/{id}")
    fun view(@PathVariable id: Long) = service.view(id)
}

/**
 * Простой текстовый протокол для запуска тестов на любом языке.
 * JSON здесь не нужен намеренно: протокол легко повторить в shell-скрипте или CI.
 */
@RestController
@RequestMapping("/api/runner", produces = [MediaType.TEXT_PLAIN_VALUE + ";charset=UTF-8"])
class RunnerController(private val service: TestRunService) {

    /** Ответ: `<id прогона> <число шагов>`. */
    @PostMapping("/start")
    fun start(
        @RequestParam(required = false) challenge: String?,
        @RequestParam(required = false) section: Section?,
        @RequestParam(defaultValue = "false") exam: Boolean,
    ): String =
        (if (exam) service.startExam() else service.start(challenge, section)).let { "${it.id} ${it.steps}" }

    /** Ответ: `STEP|номер|всего|название` или `DONE`. */
    @PostMapping("/{id}/next")
    fun next(@PathVariable id: Long): String =
        service.next(id)?.let { "STEP|${it.position}|${it.total}|${it.label}" } ?: "DONE"

    @PostMapping("/{id}/result")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun result(@PathVariable id: Long, @RequestParam exitCode: Int) = service.recordResult(id, exitCode)

    @PostMapping("/{id}/abort")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun abort(@PathVariable id: Long) = service.abort(id)

    /** Итог для вывода в терминал. */
    @GetMapping("/{id}/report")
    fun report(@PathVariable id: Long): String = service.view(id).let { run ->
        buildString {
            appendLine(run.message)
            val survived = run.variants.filter { !it.baseline && it.testsFailed == false }
            val caught = run.variants.mapNotNull { it.fault }
            if (caught.isNotEmpty()) {
                appendLine().appendLine("Пойманы:")
                caught.forEach { appendLine("  + [${it.requirement}] ${it.title}") }
            }
            if (survived.isNotEmpty()) {
                appendLine().appendLine("Выжили, тесты их не заметили:")
                survived.groupingBy { it.area }.eachCount().forEach { (area, count) -> appendLine("  - $area: $count") }
            }
        }
    }
}
