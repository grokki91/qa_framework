package qa.trainer

import org.springframework.core.io.Resource
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import org.springframework.stereotype.Component
import qa.lab.core.AppFaults
import qa.lab.core.DatabaseFaults
import qa.lab.core.EvidenceType
import qa.lab.core.FlagName
import qa.lab.core.MessagingFaults
import qa.lab.core.ObservabilityFaults
import qa.lab.core.ProtocolFaults
import qa.lab.core.RealtimeFaults
import qa.lab.core.ResilienceFaults
import qa.lab.core.SecurityFaults
import qa.lab.core.ShopFaults
import qa.lab.core.StandConditions
import tools.jackson.dataformat.yaml.YAMLMapper
import tools.jackson.module.kotlin.kotlinModule
import tools.jackson.module.kotlin.readValue
import java.security.SecureRandom

data class Requirement(val id: String, val text: String)

/** Раздел тренажёра. По нему делятся задания, охота и прогоны автотестов. */
enum class Section {
    REST, MESSAGING, PROTOCOLS, REALTIME, MOBILE, RESILIENCE, SECURITY, DATABASE, OBSERVABILITY,

    /** Нестабильные тесты. Своих дефектов и требований нет: здесь чинят не стенд, а сами тесты. */
    FLAKY,
}

data class RequirementArea(val section: Section, val area: String, val items: List<Requirement>)

data class Fault(val section: Section, val id: String, val area: String, val requirement: String, val title: String, val explanation: String)

enum class CheckType {
    /** Сервис сам замечает нужное событие. */
    EVIDENCE,

    /** Нужно найти спрятанный в системе секрет. */
    FLAG,

    /** Нужно прислать ответ на вопрос. */
    ANSWER,

    /** Нужен автотест: зелёный на исправной версии и красный на сломанной. */
    AUTOTEST,
}

data class Check(val type: CheckType, val evidence: String? = null, val flag: String? = null, val answer: String? = null)

data class Challenge(
    val id: String,
    val section: Section,
    val level: Int,
    val title: String,
    val tags: List<String>,
    val summary: String,
    val story: String,
    val goal: String,
    val faults: Set<String>,
    val check: Check,
    val hints: List<String>,
    val solution: String,
    /** Условия первых прогонов на исправной версии, см. [StandConditions]. Без них прогон один, в обычных условиях. */
    val rehearsals: List<Set<String>> = listOf(emptySet()),
    /** Команда запуска тестов, если она отличается от обычной. */
    val command: String? = null,
) {
    val points: Int get() = level * 100
}

/** Содержимое тренажёра из `resources/lab`. Ошибка в данных останавливает запуск сразу, а не в середине задания. */
@Component
class LabCatalog {

    private val yaml = YAMLMapper.builder().addModule(kotlinModule()).build()

    val requirements: List<RequirementArea> = yaml.readValue(resource("lab/requirements.yaml").inputStream)
    val faults: List<Fault> = yaml.readValue(resource("lab/faults.yaml").inputStream)
    val challenges: List<Challenge> = PathMatchingResourcePatternResolver()
        .getResources("classpath:lab/challenges/*.yaml")
        .sortedBy { it.filename }
        .map { yaml.readValue(it.inputStream) }

    private val faultsById = faults.associateBy { it.id }
    private val challengesById = challenges.associateBy { it.id }
    private val requirementIds = requirements.flatMap { it.items }.map { it.id }.toSet()

    init {
        val inCode = ShopFaults.ALL + MessagingFaults.ALL + ProtocolFaults.ALL + RealtimeFaults.ALL + AppFaults.ALL +
            ResilienceFaults.ALL + SecurityFaults.ALL + DatabaseFaults.ALL + ObservabilityFaults.ALL
        val described = faultsById.keys
        require(described == inCode) {
            "faults.yaml не совпадает с кодом: лишние ${described - inCode}, нет ${inCode - described}"
        }
        faults.forEach { require(it.requirement in requirementIds) { "${it.id}: неизвестное требование ${it.requirement}" } }
        require(challengesById.size == challenges.size) { "Повторяются идентификаторы заданий" }
        challenges.forEach(::validate)
    }

    /**
     * Дефекты раздела или всего стенда, если раздел не указан. Дефекты приложения во «всё» не входят:
     * без эмулятора их не найти, а тесты стенда их не увидят.
     */
    fun faultIds(section: Section?): List<String> =
        faults.filter { if (section == null) it.section != Section.MOBILE else it.section == section }.map { it.id }

    /** По [perSection] случайных дефектов из [sections] случайных разделов. Android и разделы без дефектов не участвуют. */
    fun randomFaultIds(sections: Int, perSection: Int): List<String> =
        (Section.entries - Section.MOBILE - Section.FLAKY).shuffled(SecureRandom()).take(sections).flatMap { faultIds(it).shuffled(SecureRandom()).take(perSection) }

    fun fault(id: String): Fault = faultsById.getValue(id)
    fun hasFault(id: String): Boolean = id in faultsById
    fun hasRequirement(id: String): Boolean = id in requirementIds
    fun challenge(id: String): Challenge? = challengesById[id]

    private fun validate(c: Challenge) {
        require(c.level in 1..4) { "${c.id}: уровень вне диапазона" }
        require(c.faults.isNotEmpty() && c.faults.all(::hasFault)) { "${c.id}: неизвестный дефект" }
        val valid = when (c.check.type) {
            CheckType.EVIDENCE -> c.check.evidence in EvidenceType.ALL
            CheckType.FLAG -> c.check.flag in FlagName.ALL
            CheckType.ANSWER -> !c.check.answer.isNullOrBlank()
            CheckType.AUTOTEST -> true
        }
        require(c.rehearsals.isNotEmpty() && c.rehearsals.all(StandConditions.ALL::containsAll)) { "${c.id}: неизвестные условия" }
        require(valid) { "${c.id}: неверно описана проверка" }
    }

    private fun resource(path: String): Resource = PathMatchingResourcePatternResolver().getResource("classpath:$path")
}
