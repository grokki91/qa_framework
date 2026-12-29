package qa.lab.core

/** Дефекты переноса данных, отчётов и транзакций. Описания — там же, где у [ShopFaults]. */
object DatabaseFaults {
    const val ROWS_LOST = "db.migration-rows-lost"
    const val AMOUNT_TRUNCATED = "db.migration-amount-truncated"
    const val TIME_SHIFTED = "db.migration-time-shifted"
    const val RERUN_DUPLICATES = "db.migration-rerun-duplicates"
    const val INDEX_MISSING = "db.index-missing"

    const val REPORT_FANOUT = "db.report-fanout"
    const val REPORT_NULL_COUPON = "db.report-null-coupon"
    const val PARTIAL_UPDATE = "db.partial-update"

    val ALL: Set<String> = linkedSetOf(
        ROWS_LOST, AMOUNT_TRUNCATED, TIME_SHIFTED, RERUN_DUPLICATES, INDEX_MISSING,
        REPORT_FANOUT, REPORT_NULL_COUPON, PARTIAL_UPDATE,
    )
}
