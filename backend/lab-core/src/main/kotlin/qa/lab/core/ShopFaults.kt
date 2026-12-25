package qa.lab.core

/**
 * Идентификаторы переключаемых дефектов магазина.
 *
 * Описание каждого дефекта, нарушенное требование и разбор лежат в trainer
 * (`resources/lab/faults.yaml`). Тест тренажёра следит, чтобы списки совпадали.
 */
object ShopFaults {
    const val DUPLICATE_EMAIL_CASE = "users.duplicate-email-case"
    const val MASS_ASSIGNMENT = "users.mass-assignment"

    const val LOGIN_ENUMERATION = "auth.login-enumeration"
    const val REFRESH_REUSE = "auth.refresh-reuse"
    const val LOGOUT_KEEPS_SESSION = "auth.logout-keeps-session"

    const val PAGINATION_GAP = "catalog.pagination-gap"
    const val PRICE_BOUNDARY = "catalog.price-boundary"
    const val SORT_AS_TEXT = "catalog.sort-as-text"
    const val ERROR_LEAK = "catalog.error-leak"
    const val LOST_UPDATE = "catalog.lost-update"

    const val PATCH_QUANTITY = "cart.patch-quantity"
    const val DISCOUNT_TRUNCATED = "cart.discount-truncated"
    const val EXPIRED_COUPON = "cart.expired-coupon"
    const val FREE_DELIVERY_BOUNDARY = "cart.free-delivery-boundary"

    const val STOCK_RACE = "orders.stock-race"
    const val IDEMPOTENCY_TTL = "orders.idempotency-ttl"
    const val FOREIGN_ORDER = "orders.foreign-order"
    const val CANCEL_SHIPPED = "orders.cancel-shipped"
    const val STOCK_NOT_RETURNED = "orders.stock-not-returned"
    const val PRICE_NOT_FROZEN = "orders.price-not-frozen"

    val ALL: Set<String> = linkedSetOf(
        DUPLICATE_EMAIL_CASE, MASS_ASSIGNMENT,
        LOGIN_ENUMERATION, REFRESH_REUSE, LOGOUT_KEEPS_SESSION,
        PAGINATION_GAP, PRICE_BOUNDARY, SORT_AS_TEXT, ERROR_LEAK, LOST_UPDATE,
        PATCH_QUANTITY, DISCOUNT_TRUNCATED, EXPIRED_COUPON, FREE_DELIVERY_BOUNDARY,
        STOCK_RACE, IDEMPOTENCY_TTL, FOREIGN_ORDER, CANCEL_SHIPPED, STOCK_NOT_RETURNED, PRICE_NOT_FROZEN,
    )
}
