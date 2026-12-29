package qa.trainer

import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import qa.lab.core.list
import qa.lab.core.one
import qa.lab.core.oneOrNull
import java.security.SecureRandom
import java.time.OffsetDateTime

enum class HuntStatus { ACTIVE, FINISHED, ABANDONED }

data class HuntReport(val requirementId: String, val correct: Boolean, val createdAt: OffsetDateTime)

data class HuntFault(val fault: Fault, val found: Boolean)

data class HuntView(
    val id: Long,
    val status: HuntStatus,
    val total: Int,
    val found: Int,
    val falseReports: Int,
    val reports: List<HuntReport>,
    val startedAt: OffsetDateTime,
    val finishedAt: OffsetDateTime?,
    /** Что было спрятано. Открывается после завершения. */
    val faults: List<HuntFault>?,
)

data class StartHuntRequest(val count: Int, val section: Section? = null)
data class HuntReportRequest(val requirementId: String)

/** Слепая охота: включены случайные дефекты, а игрок называет нарушенные требования спецификации. */
@Service
class HuntService(private val jdbc: JdbcClient, private val catalog: LabCatalog, private val lab: LabControl) {

    private data class HuntRow(
        val id: Long, val status: HuntStatus, val faultIds: String, val startedAt: OffsetDateTime, val finishedAt: OffsetDateTime?,
    )

    @Transactional
    fun start(count: Int, section: Section? = null): HuntView {
        if (count !in 1..MAX_FAULTS) throw badRequest("Можно спрятать от 1 до $MAX_FAULTS дефектов")
        if (section == Section.FLAKY) throw badRequest("В этом разделе нечего искать: дефекты спрятаны в тестах, а не на стенде")
        val chosen = catalog.faultIds(section).shuffled(SecureRandom()).take(count).toSet()
        val id = jdbc.sql("INSERT INTO hunts (fault_ids) VALUES (:faults) RETURNING id")
            .param("faults", chosen.joinToString(",")).one<Long>()
        lab.activate(LabMode.HUNT, id.toString(), chosen)
        return view(id)
    }

    fun recent(): List<HuntView> =
        jdbc.sql("SELECT * FROM hunts ORDER BY id DESC LIMIT 10").list<HuntRow>().map(::toView)

    @Transactional
    fun report(id: Long, requirementId: String): HuntView {
        val hunt = activeHunt(id)
        if (!catalog.hasRequirement(requirementId)) throw badRequest("Нет требования $requirementId")
        val violated = hunt.faultIds.toIds().map { catalog.fault(it).requirement }
        try {
            jdbc.sql("INSERT INTO hunt_reports (hunt_id, requirement_id, correct) VALUES (:id, :requirement, :correct)")
                .param("id", id).param("requirement", requirementId).param("correct", requirementId in violated).update()
        } catch (_: DuplicateKeyException) {
            throw conflict("Про $requirementId вы уже сообщали")
        }
        val view = view(id)
        return if (view.found == view.total) finish(id) else view
    }

    @Transactional
    fun finish(id: Long): HuntView {
        activeHunt(id)
        jdbc.sql("UPDATE hunts SET status = 'FINISHED', finished_at = now() WHERE id = :id").param("id", id).update()
        lab.activate(LabMode.CLEAN)
        return view(id)
    }

    private fun activeHunt(id: Long): HuntRow =
        find(id).also { if (it.status != HuntStatus.ACTIVE) throw conflict("Эта охота уже завершена") }

    private fun view(id: Long) = toView(find(id))

    private fun find(id: Long): HuntRow =
        jdbc.sql("SELECT * FROM hunts WHERE id = :id").param("id", id).oneOrNull<HuntRow>() ?: throw notFound("Охота $id не найдена")

    private fun toView(hunt: HuntRow): HuntView {
        val faults = hunt.faultIds.toIds().map(catalog::fault)
        val reports = jdbc.sql("SELECT requirement_id, correct, created_at FROM hunt_reports WHERE hunt_id = :id ORDER BY created_at")
            .param("id", hunt.id).list<HuntReport>()
        val reported = reports.map { it.requirementId }.toSet()
        return HuntView(
            hunt.id, hunt.status, faults.size, faults.count { it.requirement in reported }, reports.count { !it.correct },
            reports, hunt.startedAt, hunt.finishedAt,
            if (hunt.status == HuntStatus.ACTIVE) null else faults.map { HuntFault(it, it.requirement in reported) },
        )
    }

    private companion object {
        const val MAX_FAULTS = 5
    }
}

@RestController
@RequestMapping("/api/hunts")
class HuntController(private val service: HuntService) {

    @GetMapping
    fun recent() = service.recent()

    @PostMapping
    fun start(@RequestBody request: StartHuntRequest) = service.start(request.count, request.section)

    @PostMapping("/{id}/reports")
    fun report(@PathVariable id: Long, @RequestBody request: HuntReportRequest) = service.report(id, request.requirementId)

    @PostMapping("/{id}/finish")
    fun finish(@PathVariable id: Long) = service.finish(id)
}
