package qa.shop.orders

import io.swagger.v3.oas.annotations.tags.Tag
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import qa.lab.core.DatabaseFaults
import qa.lab.core.EvidenceType
import qa.lab.core.LabBus
import qa.lab.core.list
import qa.lab.core.one
import qa.shop.config.Secured
import qa.shop.config.recordAfterCommit
import java.math.BigDecimal
import java.time.OffsetDateTime

data class MigrationResult(val archived: Int)

data class ArchivedOrder(
    val legacyNumber: String,
    val customerEmail: String,
    val phone: String?,
    val amount: BigDecimal,
    val orderedAt: OffsetDateTime,
    val status: String,
)

/** Переносит заказы из старой программы. Можно запускать сколько угодно раз: архив каждый раз собирается заново. */
@Service
class ArchiveService(private val jdbc: JdbcClient, private val lab: LabBus) {

    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun migrate(): Int {
        // Два переноса одновременно сложились бы, а читать архив можно и во время переноса
        jdbc.sql("LOCK TABLE archive_orders IN SHARE ROW EXCLUSIVE MODE").update()
        // Дефект: перенос рассчитан на один запуск
        val previous = if (lab.isFaultOn(DatabaseFaults.RERUN_DUPLICATES)) count() else 0.also { jdbc.sql("DELETE FROM archive_orders").update() }

        // Дефект: сравнение с NULL не истинно, и заказы без телефона тихо выпадают
        val filter = if (lab.isFaultOn(DatabaseFaults.ROWS_LOST)) "phone <> ''" else "TRUE"
        // Дефект: копейки отброшены вместе с запятой
        val amount = if (lab.isFaultOn(DatabaseFaults.AMOUNT_TRUNCATED)) "split_part(amount, ',', 1)" else "replace(amount, ',', '.')"
        // Дефект: московское время принято за UTC
        val zone = if (lab.isFaultOn(DatabaseFaults.TIME_SHIFTED)) "UTC" else "Europe/Moscow"
        val archived = jdbc.sql(
            """
            INSERT INTO archive_orders (legacy_number, customer_email, phone, amount, ordered_at, status, note)
            SELECT number, customer_email, phone, replace($amount, ' ', '')::numeric, ordered_at AT TIME ZONE '$zone',
                   CASE state WHEN 'D' THEN 'DELIVERED' ELSE 'CANCELLED' END, note
              FROM legacy_orders WHERE $filter ORDER BY number
            """
        ).update()

        // Дефект: индекс остался в старой базе. Поиск работает, но читает таблицу целиком
        val index =
            if (lab.isFaultOn(DatabaseFaults.INDEX_MISSING)) "DROP INDEX IF EXISTS archive_orders_email_ix"
            else "CREATE INDEX IF NOT EXISTS archive_orders_email_ix ON archive_orders (customer_email)"
        jdbc.sql(index).update()
        jdbc.sql("ANALYZE archive_orders").update()

        if (previous > 0) lab.recordAfterCommit(EvidenceType.ARCHIVE_DUPLICATED)
        log.info("Архив собран, заказов: {}", archived)
        return archived
    }

    fun findByEmail(email: String): List<ArchivedOrder> =
        jdbc.sql(
            """
            SELECT legacy_number, customer_email, phone, amount, ordered_at, status
              FROM archive_orders WHERE customer_email = :email ORDER BY ordered_at, id
            """
        ).param("email", email).list<ArchivedOrder>()

    private fun count(): Int = jdbc.sql("SELECT count(*) FROM archive_orders").one<Int>()
}

@RestController
@RequestMapping("/api/v1/admin/archive")
@Tag(name = "Администрирование")
@Secured
class ArchiveController(private val archive: ArchiveService) {

    @PostMapping("/migration")
    fun migrate() = MigrationResult(archive.migrate())

    @GetMapping
    fun find(@RequestParam email: String): List<ArchivedOrder> = archive.findByEmail(email)
}
