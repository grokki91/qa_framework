package qa.lab.core

/** Дефекты нагрузки, отказоустойчивости и контрактов. Описания — там же, где у [ShopFaults]. */
object ResilienceFaults {
    const val PRODUCT_QUEUE = "load.product-queue"
    const val SLOWS_DOWN = "load.slows-down"
    const val MIXED_USERS = "load.mixed-users"

    const val NO_FALLBACK = "chaos.no-fallback"
    const val NO_TIMEOUT = "chaos.no-timeout"
    const val CONNECTION_HELD = "chaos.connection-held"
    const val EVENT_LOST = "chaos.event-lost"
    const val TASK_LOST = "chaos.task-lost"

    const val EVENT_TIME = "contract.event-time"
    const val STATUS_ENUM = "contract.status-enum"
    const val MISSING_DELIVERY = "contract.missing-delivery"

    /** Дефекты, которые проявляются внутри магазина. */
    val SHOP: Set<String> = linkedSetOf(
        PRODUCT_QUEUE, SLOWS_DOWN, MIXED_USERS, NO_FALLBACK, NO_TIMEOUT, CONNECTION_HELD, EVENT_LOST, EVENT_TIME, STATUS_ENUM,
    )

    /** Дефекты, которые проявляются в сервисе доставки. */
    val DELIVERY: Set<String> = linkedSetOf(TASK_LOST, MISSING_DELIVERY)

    val ALL: Set<String> = SHOP + DELIVERY
}
