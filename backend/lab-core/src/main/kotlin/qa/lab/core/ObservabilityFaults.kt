package qa.lab.core

/** Дефекты логов, метрик и трассировки: сам магазин работает верно, врёт то, что он о себе рассказывает. */
object ObservabilityFaults {
    const val ORDER_COUNTED_TWICE = "obs.order-counted-twice"
    const val DECLINE_COUNTED_AS_PAID = "obs.decline-counted-as-paid"
    const val LABEL_PER_CUSTOMER = "obs.label-per-customer"
    const val OUTBOX_GAUGE_STUCK = "obs.outbox-gauge-stuck"

    const val CORRELATION_LOST = "obs.correlation-lost"
    const val CARD_IN_LOG = "obs.card-in-log"
    const val SILENT_FAILURE = "obs.silent-failure"
    const val TRACE_TORN = "obs.trace-torn"
    const val SLOW_STEP = "obs.slow-step"

    /** Дефекты, которые проявляются внутри магазина. */
    val SHOP: Set<String> = linkedSetOf(
        ORDER_COUNTED_TWICE, DECLINE_COUNTED_AS_PAID, LABEL_PER_CUSTOMER, OUTBOX_GAUGE_STUCK,
        CORRELATION_LOST, CARD_IN_LOG, SILENT_FAILURE, TRACE_TORN,
    )

    /** Дефекты, которые проявляются в сервисе доставки. */
    val DELIVERY: Set<String> = linkedSetOf(SLOW_STEP)

    val ALL: Set<String> = SHOP + DELIVERY
}
