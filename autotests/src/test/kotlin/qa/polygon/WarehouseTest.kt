package qa.polygon

import io.grpc.Status
import io.grpc.StatusRuntimeException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowableOfType
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import qa.polygon.support.Accounts
import qa.polygon.support.Shop
import qa.polygon.support.Warehouse
import qa.polygon.warehouse.v1.GetStockRequest

@DisplayName("gRPC: склад")
class WarehouseTest {

    private val request = GetStockRequest.newBuilder().setSku("EL-1002").build()

    @Test
    @DisplayName("GRPC-1: остаток виден сотруднику, но не покупателю")
    fun stockIsVisibleToStaffOnly() {
        val stock = Warehouse.authorized(Shop.tokenOf(Accounts.SUPPORT)).getStock(request)
        assertThat(stock.available).isPositive()

        val buyer = Warehouse.authorized(Shop.tokenOf(Accounts.BUYER))
        val error = catchThrowableOfType(StatusRuntimeException::class.java) { buyer.getStock(request) }
        assertThat(error.status.code).isEqualTo(Status.Code.PERMISSION_DENIED)
    }

    // Что ещё проверить: доступ к остальным методам (GRPC-1), статусы ошибок (GRPC-2), повтор Reserve (GRPC-3),
    // срок резерва (GRPC-4), повтор Release (GRPC-5), поток остатков (GRPC-6)
}
