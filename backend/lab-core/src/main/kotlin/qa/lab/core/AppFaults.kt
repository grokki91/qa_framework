package qa.lab.core

/**
 * Дефекты Android-приложения. Сами дефекты живут в коде приложения (`android/`, `Fault.kt`),
 * а магазин только передаёт ему, какие включены. Описания — там же, где у [ShopFaults].
 */
object AppFaults {
    const val LAST_PAGE_LOST = "app.last-page-lost"
    const val OFFLINE_BLANK = "app.offline-blank"
    const val RETRY_DEAD = "app.retry-dead"
    const val LINK_IGNORED = "app.link-ignored"
    const val INPUT_LOST = "app.input-lost"
    const val DOUBLE_TAP = "app.double-tap"
    const val KOPECKS_HIDDEN = "app.kopecks-hidden"
    const val PREVIOUS_USER = "app.previous-user"

    val ALL: Set<String> = linkedSetOf(
        LAST_PAGE_LOST, OFFLINE_BLANK, RETRY_DEAD, LINK_IGNORED, INPUT_LOST, DOUBLE_TAP, KOPECKS_HIDDEN, PREVIOUS_USER,
    )
}
