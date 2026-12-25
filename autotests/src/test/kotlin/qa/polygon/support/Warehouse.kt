package qa.polygon.support

import io.grpc.ManagedChannelBuilder
import io.grpc.Metadata
import io.grpc.stub.MetadataUtils
import qa.polygon.warehouse.v1.WarehouseGrpc
import qa.polygon.warehouse.v1.WarehouseGrpc.WarehouseBlockingStub
import java.util.concurrent.TimeUnit

/** Доступ к складу по gRPC. Адрес можно поменять переменной окружения GRPC_TARGET. */
object Warehouse {

    private val channel by lazy {
        ManagedChannelBuilder.forTarget(System.getenv("GRPC_TARGET") ?: "localhost:9090").usePlaintext().build()
    }

    /** Клиент с токеном. Создавайте его перед каждым вызовом: срок ответа, 5 секунд, отсчитывается сразу. */
    fun authorized(accessToken: String): WarehouseBlockingStub {
        val headers = Metadata()
        headers.put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer $accessToken")
        return anonymous().withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers))
    }

    fun anonymous(): WarehouseBlockingStub = WarehouseGrpc.newBlockingStub(channel).withDeadlineAfter(5, TimeUnit.SECONDS)
}
