package qa.lab.core

/** Дефекты GraphQL, SOAP и gRPC. Описания — там же, где у [ShopFaults]. */
object ProtocolFaults {
    const val CURSOR_TIES = "graphql.cursor-skips-ties"
    const val NESTED_ORDERS = "graphql.nested-orders"
    const val NO_DEPTH_LIMIT = "graphql.no-depth-limit"
    const val N_PLUS_ONE = "graphql.n-plus-one"
    const val SILENT_MUTATION = "graphql.silent-mutation"

    const val VAT_ON_TOP = "soap.vat-on-top"
    const val REFUND_EXCEEDS_TOTAL = "soap.refund-exceeds-total"
    const val REFUND_DUPLICATE = "soap.refund-duplicate"
    const val SCHEMA_NOT_CHECKED = "soap.schema-not-checked"

    const val WRONG_STATUS = "grpc.wrong-status"
    const val RESERVE_NEVER_EXPIRES = "grpc.reserve-never-expires"
    const val DOUBLE_RELEASE = "grpc.double-release"
    const val WATCH_DECREASE_ONLY = "grpc.watch-decrease-only"
    const val WATCH_OPEN_ACCESS = "grpc.watch-open-access"

    val ALL: Set<String> = linkedSetOf(
        CURSOR_TIES, NESTED_ORDERS, NO_DEPTH_LIMIT, N_PLUS_ONE, SILENT_MUTATION,
        VAT_ON_TOP, REFUND_EXCEEDS_TOTAL, REFUND_DUPLICATE, SCHEMA_NOT_CHECKED,
        WRONG_STATUS, RESERVE_NEVER_EXPIRES, DOUBLE_RELEASE, WATCH_DECREASE_ONLY, WATCH_OPEN_ACCESS,
    )
}
