package qa.trainer

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

data class StandView(
    val mode: LabMode,
    val ref: String?,
    val title: String,
    /** Список виден только в свободном режиме: в остальных это был бы спойлер. */
    val faultIds: Set<String>?,
    val links: TrainerProperties.Links,
    /** Сервисы, которые не отвечают. */
    val unavailable: List<String>,
    /** Связи между сервисами, оборванные или замедленные через Toxiproxy. */
    val brokenLinks: List<String>,
)

data class FaultSelection(val faultIds: Set<String>)

@RestController
@RequestMapping("/api")
class StandController(
    private val lab: LabControl,
    private val catalog: LabCatalog,
    private val stand: StandClient,
    private val properties: TrainerProperties,
) {
    @GetMapping("/stand")
    fun state(): StandView {
        val state = lab.current()
        val title = when (state.mode) {
            LabMode.CLEAN -> "Исправная версия"
            LabMode.FREE -> "Свободный режим"
            LabMode.CHALLENGE -> catalog.challenge(state.ref!!)?.title ?: "Задание"
            LabMode.HUNT -> "Слепая охота"
            LabMode.TEST_RUN -> "Проверка автотестов"
            LabMode.EXAM -> "Экзамен"
        }
        return StandView(
            state.mode, state.ref, title,
            state.faultIds.takeIf { state.mode == LabMode.FREE || state.mode == LabMode.CLEAN },
            properties.links, stand.unavailable(), stand.brokenLinks(),
        )
    }

    @PostMapping("/stand/clean")
    fun clean(): StandView {
        lab.activate(LabMode.CLEAN)
        return state()
    }

    /** Возвращает начальные данные, не меняя режим и включённые дефекты. */
    @PostMapping("/stand/reset-data")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun resetData() = stand.resetData()

    @GetMapping("/requirements")
    fun requirements() = catalog.requirements

    @GetMapping("/faults")
    fun faults() = catalog.faults

    @PutMapping("/faults")
    fun selectFaults(@RequestBody selection: FaultSelection): StandView {
        val unknown = selection.faultIds.filterNot(catalog::hasFault)
        if (unknown.isNotEmpty()) throw badRequest("Неизвестные дефекты: ${unknown.joinToString()}")
        val mode = if (selection.faultIds.isEmpty()) LabMode.CLEAN else LabMode.FREE
        lab.activate(mode, faultIds = selection.faultIds, resetData = false)
        return state()
    }
}
