package qa.shop.warehouse

import com.google.protobuf.Timestamp
import io.grpc.BindableService
import io.grpc.Context
import io.grpc.Contexts
import io.grpc.Metadata
import io.grpc.MethodDescriptor.MethodType
import io.grpc.ServerCall
import io.grpc.ServerCallHandler
import io.grpc.ServerInterceptor
import io.grpc.Status
import io.grpc.StatusException
import io.grpc.StatusRuntimeException
import io.grpc.protobuf.services.ProtoReflectionService
import io.grpc.stub.ServerCallStreamObserver
import io.grpc.stub.StreamObserver
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.grpc.server.GlobalServerInterceptor
import org.springframework.grpc.server.exception.GrpcExceptionHandler
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import qa.lab.core.FlagName
import qa.lab.core.LabBus
import qa.lab.core.ProtocolFaults
import qa.polygon.warehouse.v1.GetStockRequest
import qa.polygon.warehouse.v1.ReleaseRequest
import qa.polygon.warehouse.v1.Reservation
import qa.polygon.warehouse.v1.ReservationStatus
import qa.polygon.warehouse.v1.ReserveRequest
import qa.polygon.warehouse.v1.Stock
import qa.polygon.warehouse.v1.WarehouseGrpc
import qa.polygon.warehouse.v1.WatchStockRequest
import qa.shop.users.User
import qa.shop.users.UserRepository
import java.util.UUID

/** Склад для внутренних систем. Контракт — в `warehouse.proto`. */
@Service
class WarehouseGrpcService(
    private val reservations: Reservations,
    private val watchers: StockWatchers,
    private val lab: LabBus,
) : WarehouseGrpc.WarehouseImplBase() {

    override fun getStock(request: GetStockRequest, response: StreamObserver<Stock>) =
        response.reply(reservations.stock(request.sku).toMessage(withKey = false, lab))

    override fun reserve(request: ReserveRequest, response: StreamObserver<Reservation>) =
        response.reply(reservations.reserve(request.reservationId, request.sku, request.quantity, request.ttlSeconds).toMessage())

    override fun release(request: ReleaseRequest, response: StreamObserver<Reservation>) =
        response.reply(reservations.release(request.reservationId).toMessage())

    override fun watchStock(request: WatchStockRequest, response: StreamObserver<Stock>) {
        // Покупатель попадает сюда только из-за дефекта. Сотруднику секрет не показываем: иначе задание решалось бы его паролем
        val withKey = !WarehouseAccess.USER.get().isStaff
        watchers.add(request.sku, withKey, response as ServerCallStreamObserver<Stock>)
    }

    private fun <T> StreamObserver<T>.reply(message: T) {
        onNext(message)
        onCompleted()
    }

    private fun StoredReservation.toMessage(): Reservation = Reservation.newBuilder()
        .setReservationId(reservationId).setSku(sku).setQuantity(quantity)
        .setStatus(
            when (status) {
                ReservationState.ACTIVE -> ReservationStatus.RESERVATION_STATUS_ACTIVE
                ReservationState.RELEASED -> ReservationStatus.RESERVATION_STATUS_RELEASED
                ReservationState.EXPIRED -> ReservationStatus.RESERVATION_STATUS_EXPIRED
            }
        )
        .setExpiresAt(Timestamp.newBuilder().setSeconds(expiresAt.toEpochSecond()).setNanos(expiresAt.nano))
        .build()
}

fun StockLevel.toMessage(withKey: Boolean, lab: LabBus): Stock {
    val key = if (withKey) lab.flag(FlagName.OPEN_STREAM) else null
    val location = "Стеллаж $shelf" + key?.let { ", код замка $it" }.orEmpty()
    return Stock.newBuilder().setSku(sku).setAvailable(available).setReserved(reserved).setLocation(location).build()
}

/** Пускает к складу только сотрудников. Проверка состояния и рефлексия открыты всем. */
@Component
@GlobalServerInterceptor
class WarehouseAccess(private val jwt: JwtDecoder, private val users: UserRepository, private val lab: LabBus) : ServerInterceptor {

    override fun <Q : Any, R : Any> interceptCall(
        call: ServerCall<Q, R>, headers: Metadata, next: ServerCallHandler<Q, R>,
    ): ServerCall.Listener<Q> {
        val method = call.methodDescriptor
        if (method.serviceName != WarehouseGrpc.SERVICE_NAME) return next.startCall(call, headers)

        val user = userOf(headers.get(AUTHORIZATION)) ?: return call.reject(Status.UNAUTHENTICATED, "Нужен действующий access-токен")
        // Дефект: проверку роли написали для обычных вызовов и забыли про потоковые
        val skipped = method.type != MethodType.UNARY && lab.isFaultOn(ProtocolFaults.WATCH_OPEN_ACCESS)
        if (!user.isStaff && !skipped) return call.reject(Status.PERMISSION_DENIED, "Недостаточно прав")
        return Contexts.interceptCall(Context.current().withValue(USER, user), call, headers, next)
    }

    private fun <Q, R> ServerCall<Q, R>.reject(status: Status, description: String): ServerCall.Listener<Q> {
        close(status.withDescription(description), Metadata())
        return object : ServerCall.Listener<Q>() {}
    }

    private fun userOf(header: String?): User? {
        if (header == null || !header.startsWith("Bearer ", ignoreCase = true)) return null
        val subject = try {
            jwt.decode(header.substring("Bearer ".length).trim()).subject
        } catch (_: JwtException) {
            return null
        }
        return runCatching { UUID.fromString(subject) }.getOrNull()?.let(users::findById)
    }

    companion object {
        val USER: Context.Key<User> = Context.key("user")
        private val AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER)
    }
}

@Configuration
class WarehouseReflection {

    /** Spring включает только рефлексию v1, а часть инструментов до сих пор спрашивает v1alpha. */
    @Bean
    @Suppress("DEPRECATION")
    fun oldReflection(): BindableService = ProtoReflectionService.newInstance()
}

/** Неожиданные ошибки уходят в журнал, а клиент видит только INTERNAL. */
@Component
class WarehouseErrors : GrpcExceptionHandler {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun handleException(exception: Throwable): StatusException {
        if (exception is StatusRuntimeException) return exception.status.asException()
        log.error("Unexpected error", exception)
        return Status.INTERNAL.withDescription("Внутренняя ошибка сервера").asException()
    }
}
