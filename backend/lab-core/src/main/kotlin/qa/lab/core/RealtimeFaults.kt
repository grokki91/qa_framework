package qa.lab.core

/** Дефекты WebSocket, SSE и сквозных сценариев. Описания — там же, где у [ShopFaults]. */
object RealtimeFaults {
    const val REPLAY_LOST = "sse.replay-lost"
    const val REPLAY_FOREIGN = "sse.replay-foreign"
    const val ENDLESS_RECONNECT = "sse.endless-reconnect"

    const val CHAT_ROLE_TRUSTED = "chat.role-trusted"
    const val CHAT_DUPLICATE = "chat.duplicate-message"
    const val CHAT_LEAK = "chat.leak-to-others"
    const val CHAT_ERROR_CLOSES = "chat.error-closes"

    const val COURIER_NOT_STREAMED = "flow.courier-not-streamed"
    const val CANCEL_WITHOUT_REFUND = "flow.cancel-without-refund"
    const val ADDRESS_TRUNCATED = "flow.address-truncated"

    /** Дефекты, которые проявляются внутри магазина. */
    val SHOP: Set<String> = linkedSetOf(
        REPLAY_LOST, REPLAY_FOREIGN, ENDLESS_RECONNECT,
        CHAT_ROLE_TRUSTED, CHAT_DUPLICATE, CHAT_LEAK, CHAT_ERROR_CLOSES,
        COURIER_NOT_STREAMED, CANCEL_WITHOUT_REFUND,
    )

    /** Дефекты, которые проявляются в сервисе доставки. */
    val DELIVERY: Set<String> = linkedSetOf(ADDRESS_TRUNCATED)

    val ALL: Set<String> = SHOP + DELIVERY
}
