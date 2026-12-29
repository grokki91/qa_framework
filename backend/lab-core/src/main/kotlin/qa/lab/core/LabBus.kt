package qa.lab.core

import org.springframework.data.redis.core.StringRedisTemplate

/**
 * Общая шина между тренажёром и тестируемыми сервисами.
 *
 * Тренажёр пишет включённые дефекты и флаги, сервисы их читают и отправляют обратно
 * следы воспроизведения. Кэша нет намеренно: переключение действует со следующего запроса,
 * иначе прогон автотестов по вариантам был бы нестабильным.
 */
class LabBus(private val redis: StringRedisTemplate) {

    fun isFaultOn(faultId: String): Boolean =
        redis.opsForSet().isMember(FAULTS_KEY, faultId) == true

    fun activeFaults(): Set<String> =
        redis.opsForSet().members(FAULTS_KEY).orEmpty().filterNotNull().toSet()

    fun setActiveFaults(faultIds: Set<String>) {
        redis.delete(FAULTS_KEY)
        if (faultIds.isNotEmpty()) {
            redis.opsForSet().add(FAULTS_KEY, *faultIds.toTypedArray())
        }
    }

    /** @see StandConditions */
    fun isConditionOn(condition: String): Boolean =
        redis.opsForSet().isMember(CONDITIONS_KEY, condition) == true

    fun setConditions(conditions: Set<String>) {
        redis.delete(CONDITIONS_KEY)
        if (conditions.isNotEmpty()) {
            redis.opsForSet().add(CONDITIONS_KEY, *conditions.toTypedArray())
        }
    }

    fun flag(name: String): String? = redis.opsForHash<String, String>().get(FLAGS_KEY, name)

    fun setFlags(flags: Map<String, String>) {
        redis.delete(FLAGS_KEY)
        if (flags.isNotEmpty()) {
            redis.opsForHash<String, String>().putAll(FLAGS_KEY, flags)
        }
    }

    fun recordEvidence(type: String) {
        redis.opsForList().rightPush(EVIDENCE_KEY, type)
    }

    fun drainEvidence(): List<String> =
        generateSequence { redis.opsForList().leftPop(EVIDENCE_KEY) }.toList()

    /** Начало текущего занятия. Более ранние сообщения из брокеров считаются чужими. */
    fun worldStartedAt(): Long? = redis.opsForValue().get(WORLD_KEY)?.toLong()

    fun startNewWorld() {
        redis.opsForValue().set(WORLD_KEY, System.currentTimeMillis().toString())
    }

    private companion object {
        const val FAULTS_KEY = "lab:faults"
        const val CONDITIONS_KEY = "lab:conditions"
        const val FLAGS_KEY = "lab:flags"
        const val EVIDENCE_KEY = "lab:evidence"
        const val WORLD_KEY = "lab:world-started-at"
    }
}
