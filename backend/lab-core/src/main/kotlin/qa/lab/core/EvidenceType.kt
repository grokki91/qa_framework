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

    const val PASSWORD_GUESSED = "password-guessed"
    const val UNSIGNED_ADMIN = "unsigned-admin"

    const val APP_DOUBLE_TAP = "app-double-tap"

    const val MIXED_USERS = "mixed-users"
    const val EVENT_LOST = "event-lost"

    const val ARCHIVE_DUPLICATED = "archive-duplicated"
    const val PARTIAL_UPDATE = "partial-update"
    const val BLIND_ALERT = "blind-alert"

    val ALL: Set<String> = setOf(
        EXPIRED_COUPON_ORDER, NON_POSITIVE_TOTAL, ZOMBIE_SESSION, SELF_MADE_ADMIN, OVERSOLD, DUPLICATE_BY_KEY,
        SUPPLY_APPLIED_TWICE, INTAKE_BLOCKED, NOTIFICATION_LOST, DELIVERY_ROLLED_BACK, DELIVERED_WITHOUT_SHIPPING,
        DEEP_QUERY, OVER_REFUNDED, STOCK_FROM_NOWHERE, FAKE_SUPPORT, ADDRESS_TRUNCATED,
        PASSWORD_GUESSED, UNSIGNED_ADMIN, APP_DOUBLE_TAP, MIXED_USERS, EVENT_LOST,
        ARCHIVE_DUPLICATED, PARTIAL_UPDATE, BLIND_ALERT,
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
    const val SPARE_FILES = "spare-files"
    const val SHARED_LINK = "shared-link"
    const val SHOPPING_LIST = "shopping-list"
    const val CURIOUS_SERVER = "curious-server"
    const val PARTNER_KEY = "partner-key"
    const val BROKEN_BRIDGE = "broken-bridge"
    const val LOST_ORDER = "lost-order"
    const val CHATTY_LOG = "chatty-log"

    val ALL: Set<String> = setOf(
        FOREIGN_ORDER, ERROR_LEAK, PHANTOM_PAID, GRAPH_WALK, OPEN_STREAM, FOREIGN_PAST,
        SPARE_FILES, SHARED_LINK, SHOPPING_LIST, CURIOUS_SERVER, PARTNER_KEY, BROKEN_BRIDGE,
        LOST_ORDER, CHATTY_LOG,
    )
}
