package qa.lab.core

/** Топики Kafka. Это часть открытого контракта: они описаны в спецификации. */
object Topics {
    const val ORDERS = "shop.orders"
    const val ORDERS_DLT = "shop.orders.dlt"
    const val SUPPLIES = "suppliers.deliveries"
    const val SUPPLIES_DLT = "suppliers.deliveries.dlt"
    const val DELIVERY_EVENTS = "delivery.events"
}

/** Обменники и очереди RabbitMQ. */
object Rabbit {
    const val NOTIFICATIONS = "notifications"
    const val EMAIL_QUEUE = "notifications.email"
    const val SMS_QUEUE = "notifications.sms"
    const val RETRY_EXCHANGE = "notifications.retry"
    const val RETRY_QUEUE = "notifications.retry"
    const val NOTIFICATIONS_DLQ = "notifications.dlq"

    const val COURIER = "courier"
    const val TASK_KEY = "task"
    const val RESULT_KEY = "result"
    const val TASKS_QUEUE = "courier.tasks"
    const val RESULTS_QUEUE = "courier.results"
    const val RESULTS_DLQ = "courier.results.dlq"
}

/** Заголовки, которыми сервисы сопровождают сообщения. */
object MessageHeaders {
    const val EVENT_TYPE = "event-type"
    const val ERROR_CODE = "error-code"
    const val ERROR_MESSAGE = "error-message"
    const val ATTEMPT = "x-attempt"

    /** Сквозной номер действия, см. [Correlation]. */
    const val CORRELATION_ID = "x-correlation-id"

    /** Место в трассировке по стандарту W3C Trace Context. */
    const val TRACE_PARENT = "traceparent"

    /** Начало занятия, в котором появилось сообщение RabbitMQ. Чужие сообщения приходят без него. */
    const val WORLD = "x-lab-world"
}
