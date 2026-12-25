package qa.lab.core

/** Дефекты обмена сообщениями: Kafka и RabbitMQ. Описания — там же, где у [ShopFaults]. */
object MessagingFaults {
    const val EVENT_KEY = "events.random-key"
    const val EVENT_TOTAL = "events.wrong-total"
    const val PHANTOM_PAID = "events.phantom-paid"

    const val SUPPLY_DUPLICATE = "supply.duplicate-applied"
    const val SUPPLY_POISON = "supply.poison-blocks"
    const val SUPPLY_ERROR_LOST = "supply.error-lost"
    const val SUPPLY_STRICT_SCHEMA = "supply.strict-schema"

    const val NOTIFY_UNROUTABLE = "notify.unroutable"
    const val NOTIFY_DUPLICATE = "notify.duplicate-sent"
    const val NOTIFY_NO_DEAD_LETTER = "notify.no-dead-letter"

    const val STALE_EVENT = "delivery.stale-event"
    const val DUPLICATE_TASK = "delivery.duplicate-task"

    const val COURIER_TRUSTED = "courier.trusts-order-id"

    /** Дефекты, которые проявляются внутри магазина. */
    val SHOP: Set<String> = linkedSetOf(
        EVENT_KEY, EVENT_TOTAL, PHANTOM_PAID,
        SUPPLY_DUPLICATE, SUPPLY_POISON, SUPPLY_ERROR_LOST, SUPPLY_STRICT_SCHEMA,
    )

    /** Дефекты, которые проявляются в сервисе доставки. */
    val DELIVERY: Set<String> = linkedSetOf(
        NOTIFY_UNROUTABLE, NOTIFY_DUPLICATE, NOTIFY_NO_DEAD_LETTER, STALE_EVENT, DUPLICATE_TASK, COURIER_TRUSTED,
    )

    val ALL: Set<String> = SHOP + DELIVERY
}
