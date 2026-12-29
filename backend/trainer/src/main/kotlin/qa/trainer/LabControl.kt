package qa.trainer

import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import qa.lab.core.LabBus
import qa.lab.core.one
import qa.lab.core.oneOrNull
import java.security.SecureRandom
import java.util.HexFormat

enum class LabMode {
    /** Исправная версия. */
    CLEAN,

    /** Дефекты выбраны вручную. */
    FREE,
    CHALLENGE,
    HUNT,
    TEST_RUN,

    /** Первая часть экзамена. Вторая — это прогон автотестов. */
    EXAM,
}

data class LabState(val mode: LabMode, val ref: String?, val faultIds: Set<String>, val flagName: String?)

/**
 * Единственный, кто меняет состояние стенда. Режим всегда один: новый режим завершает предыдущий,
 * поэтому дефекты от разных занятий не смешиваются.
 */
@Service
class LabControl(private val jdbc: JdbcClient, private val bus: LabBus, private val stand: StandClient) : ApplicationRunner {

    private data class StateRow(val mode: LabMode, val ref: String?, val faultIds: String, val flagName: String?)

    /** Redis ничего не хранит между запусками, поэтому после старта состояние восстанавливается из базы. */
    override fun run(args: ApplicationArguments) {
        val state = current()
        publishFlag(state.flagName)
        bus.setActiveFaults(state.faultIds)
    }

    fun current(): LabState =
        jdbc.sql("SELECT mode, ref, fault_ids, flag_name FROM lab_state").one<StateRow>()
            .let { LabState(it.mode, it.ref, it.faultIds.toIds(), it.flagName) }

    /**
     * @param conditions условия исправного стенда ([qa.lab.core.StandConditions]), нужны только прогонам автотестов.
     * @param flagName секрет, который нужно спрятать в данных. Без него в системе лежат обычные значения.
     */
    @Synchronized
    fun activate(
        mode: LabMode, ref: String? = null, faultIds: Set<String> = emptySet(), flagName: String? = null, resetData: Boolean = true,
        conditions: Set<String> = emptySet(),
    ) {
        val previous = current()
        bus.setActiveFaults(emptySet())
        publishFlag(flagName)
        // До сброса: от условий зависят и начальные данные
        bus.setConditions(conditions)
        try {
            if (resetData) stand.resetData()
        } catch (e: Exception) {
            // Стенд недоступен: режим не сменился, значит и дефекты должны остаться прежними
            publishFlag(previous.flagName)
            bus.setConditions(emptySet())
            bus.setActiveFaults(previous.faultIds)
            throw e
        }
        bus.drainEvidence()

        closeOthers(mode, ref)
        jdbc.sql("UPDATE lab_state SET mode = :mode, ref = :ref, fault_ids = :faults, flag_name = :flag")
            .param("mode", mode.name).param("ref", ref).param("faults", faultIds.joinToString(",")).param("flag", flagName)
            .update()
        bus.setActiveFaults(faultIds)
    }

    fun flag(name: String): String {
        val random = ByteArray(6).also(SecureRandom()::nextBytes)
        jdbc.sql("INSERT INTO flags (name, value) VALUES (:name, :value) ON CONFLICT DO NOTHING")
            .param("name", name).param("value", "QA{$name-${HexFormat.of().formatHex(random)}}").update()
        return checkNotNull(jdbc.sql("SELECT value FROM flags WHERE name = :name").param("name", name).oneOrNull<String>())
    }

    private fun publishFlag(name: String?) {
        bus.setFlags(if (name == null) emptyMap() else mapOf(name to flag(name)))
    }

    private fun closeOthers(mode: LabMode, ref: String?) {
        val hunt = ref?.toLongOrNull().takeIf { mode == LabMode.HUNT } ?: -1
        val run = ref?.toLongOrNull().takeIf { mode == LabMode.TEST_RUN } ?: -1
        jdbc.sql("UPDATE hunts SET status = 'ABANDONED', finished_at = now() WHERE status = 'ACTIVE' AND id <> :id")
            .param("id", hunt).update()
        jdbc.sql("UPDATE test_runs SET status = 'ABORTED', finished_at = now() WHERE status = 'RUNNING' AND id <> :id")
            .param("id", run).update()

        val exam = ref?.toLongOrNull().takeIf { mode == LabMode.EXAM } ?: -1
        // Между частями экзамена стенд исправен, а вторую часть ведёт прогон, начатый для этого экзамена
        jdbc.sql(
            """
            UPDATE exams SET status = 'ABANDONED', finished_at = now()
             WHERE (status = 'HUNTING' AND id <> :exam)
                OR (status = 'TESTING' AND :mode <> 'CLEAN'
                    AND NOT EXISTS (SELECT 1 FROM test_runs r WHERE r.id = :run AND r.exam_id = exams.id))
            """
        ).param("exam", exam).param("mode", mode.name).param("run", run).update()
    }
}

fun String.toIds(): Set<String> = split(",").filter { it.isNotBlank() }.toSet()
