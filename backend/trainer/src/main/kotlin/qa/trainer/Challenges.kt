package qa.trainer

import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import qa.lab.core.LabBus
import qa.lab.core.list
import java.time.OffsetDateTime
import kotlin.math.max

enum class ChallengeStatus { NEW, IN_PROGRESS, SOLVED, GAVE_UP }

data class Progress(
    val challengeId: String,
    val startedAt: OffsetDateTime,
    val solvedAt: OffsetDateTime?,
    val hintsUsed: Int,
    val gaveUp: Boolean,
    val score: Int,
)

data class ChallengeSummary(
    val id: String,
    val section: Section,
    val level: Int,
    val title: String,
    val summary: String,
    val tags: List<String>,
    val points: Int,
    val checkType: CheckType,
    val status: ChallengeStatus,
    val score: Int,
    val active: Boolean,
)

data class Breakdown(val solution: String, val faults: List<Fault>)

data class ChallengeView(
    val summary: ChallengeSummary,
    val story: String,
    val goal: String,
    val hintsTotal: Int,
    val hints: List<String>,
    /** Команда запуска тестов. null — обычная для стартового проекта. */
    val command: String?,
    /** Открывается только после решения или отказа. */
    val breakdown: Breakdown?,
)

data class AnswerRequest(val answer: String?)
data class AnswerResult(val correct: Boolean)

@Service
class ChallengeService(private val jdbc: JdbcClient, private val catalog: LabCatalog, private val lab: LabControl) {

    fun list(): List<ChallengeSummary> {
        val progress = allProgress()
        val state = lab.current()
        return catalog.challenges.map { summary(it, progress[it.id], state) }
    }

    fun view(id: String): ChallengeView {
        val challenge = find(id)
        val progress = allProgress()[id]
        val summary = summary(challenge, progress, lab.current())
        val finished = summary.status == ChallengeStatus.SOLVED || summary.status == ChallengeStatus.GAVE_UP
        return ChallengeView(
            summary, challenge.story, challenge.goal, challenge.hints.size,
            challenge.hints.take(progress?.hintsUsed ?: 0), challenge.command,
            if (finished) Breakdown(challenge.solution, challenge.faults.map(catalog::fault)) else null,
        )
    }

    fun start(id: String): ChallengeView {
        val challenge = find(id)
        lab.activate(LabMode.CHALLENGE, id, challenge.faults, challenge.check.flag)
        touch(id)
        return view(id)
    }

    fun revealHint(id: String): ChallengeView {
        val challenge = find(id)
        touch(id)
        jdbc.sql("UPDATE challenge_progress SET hints_used = least(hints_used + 1, :total) WHERE challenge_id = :id")
            .param("total", challenge.hints.size).param("id", id).update()
        return view(id)
    }

    fun giveUp(id: String): ChallengeView {
        find(id)
        touch(id)
        jdbc.sql("UPDATE challenge_progress SET gave_up = TRUE WHERE challenge_id = :id AND solved_at IS NULL")
            .param("id", id).update()
        return view(id)
    }

    fun answer(id: String, answer: String): AnswerResult {
        val challenge = find(id)
        val expected = when (challenge.check.type) {
            CheckType.ANSWER -> challenge.check.answer!!
            CheckType.FLAG -> lab.flag(challenge.check.flag!!)
            else -> throw badRequest("Это задание проверяется без ввода ответа")
        }
        val correct = answer.trim().equals(expected, ignoreCase = challenge.check.type == CheckType.ANSWER)
        if (correct) markSolved(id)
        return AnswerResult(correct)
    }

    fun markSolved(id: String) {
        val challenge = find(id)
        touch(id)
        val progress = allProgress().getValue(id)
        val score = if (progress.gaveUp) 0 else max(challenge.points * (5 - progress.hintsUsed) / 5, challenge.points * 2 / 5)
        jdbc.sql("UPDATE challenge_progress SET solved_at = now(), score = :score WHERE challenge_id = :id AND solved_at IS NULL")
            .param("score", score).param("id", id).update()
    }

    fun resetProgress() {
        jdbc.sql("DELETE FROM challenge_progress").update()
    }

    fun find(id: String): Challenge = catalog.challenge(id) ?: throw notFound("Задание $id не найдено")

    private fun touch(id: String) {
        jdbc.sql("INSERT INTO challenge_progress (challenge_id) VALUES (:id) ON CONFLICT DO NOTHING").param("id", id).update()
    }

    private fun allProgress(): Map<String, Progress> =
        jdbc.sql("SELECT * FROM challenge_progress").list<Progress>().associateBy { it.challengeId }

    private fun summary(c: Challenge, progress: Progress?, state: LabState) = ChallengeSummary(
        c.id, c.section, c.level, c.title, c.summary, c.tags, c.points, c.check.type,
        status = when {
            progress == null -> ChallengeStatus.NEW
            progress.solvedAt != null -> ChallengeStatus.SOLVED
            progress.gaveUp -> ChallengeStatus.GAVE_UP
            else -> ChallengeStatus.IN_PROGRESS
        },
        score = progress?.score ?: 0,
        active = state.mode == LabMode.CHALLENGE && state.ref == c.id,
    )
}

/** Засчитывает задания, в которых сервис сам сообщает о воспроизведённом дефекте. */
@Component
class EvidenceWatcher(private val bus: LabBus, private val lab: LabControl, private val challenges: ChallengeService) {

    @Scheduled(fixedDelay = 300)
    fun check() {
        val evidence = bus.drainEvidence()
        if (evidence.isEmpty()) return

        val state = lab.current()
        if (state.mode != LabMode.CHALLENGE) return
        val challenge = challenges.find(checkNotNull(state.ref))
        if (challenge.check.type == CheckType.EVIDENCE && challenge.check.evidence in evidence) {
            challenges.markSolved(challenge.id)
        }
    }
}

@RestController
@RequestMapping("/api/challenges")
class ChallengeController(private val service: ChallengeService) {

    @GetMapping
    fun list() = service.list()

    @GetMapping("/{id}")
    fun view(@PathVariable id: String) = service.view(id)

    @PostMapping("/{id}/start")
    fun start(@PathVariable id: String) = service.start(id)

    @PostMapping("/{id}/hint")
    fun hint(@PathVariable id: String) = service.revealHint(id)

    @PostMapping("/{id}/give-up")
    fun giveUp(@PathVariable id: String) = service.giveUp(id)

    @PostMapping("/{id}/answer")
    fun answer(@PathVariable id: String, @RequestBody request: AnswerRequest) = service.answer(id, request.answer.orEmpty())

    @PostMapping("/reset-progress")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun resetProgress() = service.resetProgress()
}
