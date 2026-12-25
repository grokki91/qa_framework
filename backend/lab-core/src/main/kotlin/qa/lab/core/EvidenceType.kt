package qa.lab.core

/** Следы, по которым тренажёр сам понимает, что дефект воспроизведён. */
object EvidenceType {
    const val EXPIRED_COUPON_ORDER = "expired-coupon-order"
    const val NON_POSITIVE_TOTAL = "non-positive-total"
    const val ZOMBIE_SESSION = "zombie-session"
    const val SELF_MADE_ADMIN = "self-made-admin"
    const val OVERSOLD = "oversold"
    const val DUPLICATE_BY_KEY = "duplicate-by-key"

    val ALL: Set<String> = setOf(
        EXPIRED_COUPON_ORDER, NON_POSITIVE_TOTAL, ZOMBIE_SESSION, SELF_MADE_ADMIN, OVERSOLD, DUPLICATE_BY_KEY,
    )
}

/** Секреты, которые тренажёр прячет в системе, а решающий должен найти. */
object FlagName {
    const val FOREIGN_ORDER = "foreign-order"
    const val ERROR_LEAK = "error-leak"

    val ALL: Set<String> = setOf(FOREIGN_ORDER, ERROR_LEAK)
}
