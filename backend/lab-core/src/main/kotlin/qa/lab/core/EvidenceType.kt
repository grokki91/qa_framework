package qa.lab.core

/** Следы, по которым тренажёр сам понимает, что дефект воспроизведён. */
object EvidenceType {
    const val EXPIRED_COUPON_ORDER = "expired-coupon-order"
    const val NON_POSITIVE_TOTAL = "non-positive-total"
    const val ZOMBIE_SESSION = "zombie-session"
    const val SELF_MADE_ADMIN = "self-made-admin"
    const val OVERSOLD = "oversold"
    const val DUPLICATE_BY_KEY = "duplicate-by-key"

    const val SUPPLY_APPLIED_TWICE = "supply-applied-twice"
    const val INTAKE_BLOCKED = "intake-blocked"
    const val NOTIFICATION_LOST = "notification-lost"
    const val DELIVERY_ROLLED_BACK = "delivery-rolled-back"
    const val DELIVERED_WITHOUT_SHIPPING = "delivered-without-shipping"

    const val DEEP_QUERY = "deep-query"
    const val OVER_REFUNDED = "over-refunded"
    const val STOCK_FROM_NOWHERE = "stock-from-nowhere"

    const val FAKE_SUPPORT = "fake-support"
    const val ADDRESS_TRUNCATED = "address-truncated"

    val ALL: Set<String> = setOf(
        EXPIRED_COUPON_ORDER, NON_POSITIVE_TOTAL, ZOMBIE_SESSION, SELF_MADE_ADMIN, OVERSOLD, DUPLICATE_BY_KEY,
        SUPPLY_APPLIED_TWICE, INTAKE_BLOCKED, NOTIFICATION_LOST, DELIVERY_ROLLED_BACK, DELIVERED_WITHOUT_SHIPPING,
        DEEP_QUERY, OVER_REFUNDED, STOCK_FROM_NOWHERE, FAKE_SUPPORT, ADDRESS_TRUNCATED,
    )
}

/** Секреты, которые тренажёр прячет в системе, а решающий должен найти. */
object FlagName {
    const val FOREIGN_ORDER = "foreign-order"
    const val ERROR_LEAK = "error-leak"
    const val PHANTOM_PAID = "phantom-paid"
    const val GRAPH_WALK = "graph-walk"
    const val OPEN_STREAM = "open-stream"
    const val FOREIGN_PAST = "foreign-past"

    val ALL: Set<String> = setOf(FOREIGN_ORDER, ERROR_LEAK, PHANTOM_PAID, GRAPH_WALK, OPEN_STREAM, FOREIGN_PAST)
}
