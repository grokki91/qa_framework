package qa.shop.orders

import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import qa.lab.core.AppFaults
import qa.lab.core.EvidenceType
import qa.lab.core.LabBus
import qa.lab.core.FlagName
import qa.lab.core.MessagingFaults
import qa.lab.core.ObservabilityFaults
import qa.lab.core.RealtimeFaults
import qa.lab.core.ShopFaults
import qa.shop.billing.Refunds
import qa.shop.cart.CartItem
import qa.shop.cart.CartRepository
import qa.shop.cart.Coupon
import qa.shop.cart.Pricing
import qa.shop.cart.Totals
import qa.shop.cart.insufficientStock
import qa.shop.common.ApiException
import qa.shop.common.PageResponse
import qa.shop.common.conflict
import qa.shop.common.notFound
import qa.shop.common.sha256
import qa.shop.common.unprocessable
import qa.shop.config.ShopMetrics
import qa.shop.config.ShopProperties
import qa.shop.config.recordAfterCommit
import qa.shop.messaging.OrderEvents
import qa.shop.users.User
import java.math.BigDecimal
import java.time.OffsetDateTime

data class OrderDetails(val order: Order, val items: List<OrderItem>)

data class PlacedOrder(val details: OrderDetails, val replayed: Boolean)

@Service
class OrderService(
    private val orders: OrderRepository,
    private val stock: StockRepository,
    private val carts: CartRepository,
    private val pricing: Pricing,
    private val lab: LabBus,
    private val properties: ShopProperties,
    private val events: OrderEvents,
    private val history: OrderHistory,
    private val refunds: Refunds,
    private val metrics: ShopMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun place(user: User, address: String, comment: String?, idempotencyKey: String?): PlacedOrder {
        carts.lock(user.id)
        val requestHash = sha256("$address\n${comment.orEmpty()}")

        val previous = idempotencyKey?.let { orders.findIdempotencyRecord(user.id, it) }
        if (previous != null && !isForgotten(previous)) {
            if (previous.requestHash != requestHash) {
                throw unprocessable("IDEMPOTENCY_KEY_REUSED", "Этот Idempotency-Key уже использован с другим запросом")
            }
            metrics.orderReplayed(user)
            log.info("Повтор оформления, возвращаем прежний заказ order={}", previous.orderId)
            return PlacedOrder(details(checkNotNull(orders.find(previous.orderId))), replayed = true)
        }

        val items = carts.items(user.id)
        if (items.isEmpty()) {
            // Приложение отправило заказ дважды: первый оформлен, а покупателю покажут отказ на второй
            if (lab.isFaultOn(AppFaults.DOUBLE_TAP) && idempotencyKey == null && orders.placedRecently(user.id)) {
                lab.recordEvidence(EvidenceType.APP_DOUBLE_TAP)
            }
            throw conflict("CART_EMPTY", "Корзина пуста")
        }
        val coupon = carts.coupon(user.id)
        if (coupon != null && pricing.isExpired(coupon)) throw unprocessable("COUPON_EXPIRED", "Срок действия купона истёк")
        val totals = pricing.calculate(items, coupon)

        takeStock(items)
        val orderId = orders.insert(user.id, address, comment, coupon?.code, totals, items)
        carts.clear(user.id)
        if (idempotencyKey != null) orders.saveIdempotencyKey(user.id, idempotencyKey, requestHash, orderId)

        val order = checkNotNull(orders.find(orderId))
        events.statusChanged(order)
        history.add(orderId, order.status)
        log.info("Заказ создан order={} status={} total={} user={}", orderId, order.status, order.total, user.id)
        metrics.orderCreated(user)
        recordEvidence(items, coupon, totals, repeatedKey = previous != null)
        return PlacedOrder(details(order), replayed = false)
    }

    /** Чужой заказ неотличим от несуществующего. Сотрудники видят заказ без личного комментария покупателя. */
    @Transactional(readOnly = true)
    fun get(user: User, orderId: Long): OrderDetails {
        val order = orders.find(orderId) ?: throw orderNotFound(orderId)
        val details = when {
            order.userId == user.id -> details(order)
            user.isStaff -> details(order.copy(comment = null))
            lab.isFaultOn(ShopFaults.FOREIGN_ORDER) -> details(order)
            else -> throw orderNotFound(orderId)
        }
        return if (lab.isFaultOn(ShopFaults.PRICE_NOT_FROZEN)) recalculated(details.order) else details
    }

    fun list(user: User, status: OrderStatus?, page: Int, size: Int): PageResponse<Order> =
        orders.search(user.id, status, page, size)

    /** Заказы всех покупателей. Доступ проверяет SecurityConfig. */
    fun listAll(status: OrderStatus?, page: Int, size: Int): PageResponse<Order> = orders.search(null, status, page, size)

    @Transactional
    fun pay(user: User, orderId: Long, cardNumber: String): OrderDetails {
        val order = ownForUpdate(user, orderId)
        if (order.status != OrderStatus.NEW) throw invalidTransition(order.status, OrderStatus.PAID)
        logCharge(orderId, cardNumber)
        if (cardNumber != ACCEPTED_CARD) {
            metrics.paymentDeclined()
            log.info("Банк отклонил оплату order={}", orderId)
            events.paymentDeclined(order)
            throw ApiException(HttpStatus.PAYMENT_REQUIRED, "PAYMENT_DECLINED", "Банк отклонил оплату")
        }
        metrics.paymentAccepted()
        return changeStatus(order, OrderStatus.PAID)
    }

    @Transactional
    fun cancel(user: User, orderId: Long): OrderDetails {
        val order = ownForUpdate(user, orderId)
        val cancellable = when (order.status) {
            OrderStatus.NEW, OrderStatus.PAID -> true
            OrderStatus.ASSEMBLING, OrderStatus.SHIPPED -> lab.isFaultOn(ShopFaults.CANCEL_SHIPPED)
            OrderStatus.DELIVERED, OrderStatus.CANCELLED -> false
        }
        if (!cancellable) throw invalidTransition(order.status, OrderStatus.CANCELLED)

        if (!lab.isFaultOn(ShopFaults.STOCK_NOT_RETURNED)) {
            orders.items(orderId).forEach { stock.putBack(it.productId, it.quantity) }
        }
        // Дефект: деньги за оплаченный заказ остаются у магазина
        if (order.status != OrderStatus.NEW && !lab.isFaultOn(RealtimeFaults.CANCEL_WITHOUT_REFUND)) refundRest(order)
        return changeStatus(order, OrderStatus.CANCELLED)
    }

    @Transactional
    fun advance(orderId: Long, target: OrderStatus): OrderDetails {
        val order = orders.findForUpdate(orderId) ?: throw orderNotFound(orderId)
        if (order.status.nextByStaff() != target) throw invalidTransition(order.status, target)
        return changeStatus(order, target).let { it.copy(order = it.order.copy(comment = null)) }
    }

    /** Курьер отдал заказ. Опоздавшие и лишние сообщения ничего не меняют. */
    @Transactional
    fun completeDelivery(orderId: Long) {
        val order = orders.findForUpdate(orderId) ?: return
        val shipped = order.status == OrderStatus.SHIPPED
        val notShippedYet = order.status in setOf(OrderStatus.NEW, OrderStatus.PAID, OrderStatus.ASSEMBLING)
        if (!shipped) {
            if (!notShippedYet || !lab.isFaultOn(MessagingFaults.COURIER_TRUSTED)) return
            lab.recordAfterCommit(EvidenceType.DELIVERED_WITHOUT_SHIPPING)
        }
        // Дефект: статус меняется, но подписчики потока об этом не узнают
        changeStatus(order, OrderStatus.DELIVERED, visibleInStream = !lab.isFaultOn(RealtimeFaults.COURIER_NOT_STREAMED))
    }

    private fun logCharge(orderId: Long, cardNumber: String) {
        if (!lab.isFaultOn(ObservabilityFaults.CARD_IN_LOG)) return log.info("Отправляем оплату в банк order={}", orderId)
        // Дефект: отладочная строка с секретами осталась в рабочем логе
        log.info("Отправляем оплату в банк order={} card={} terminalKey={}", orderId, cardNumber, lab.flag(FlagName.CHATTY_LOG) ?: "tk_test_0000")
    }

    /** Часть денег могла уже вернуть бухгалтерия. */
    private fun refundRest(order: Order) {
        val rest = order.total - refunds.total(order.id)
        if (rest > BigDecimal.ZERO) refunds.add("order-cancelled:${order.id}", order.id, rest, "Отмена заказа")
    }

    private fun changeStatus(order: Order, status: OrderStatus, visibleInStream: Boolean = true): OrderDetails {
        orders.setStatus(order.id, status)
        if (visibleInStream) history.add(order.id, status)
        log.info("Статус заказа изменён order={} {} -> {}", order.id, order.status, status)
        val changed = order.copy(status = status)
        events.statusChanged(changed)
        return details(changed)
    }

    private fun takeStock(items: List<CartItem>) {
        val racy = lab.isFaultOn(ShopFaults.STOCK_RACE)
        // Позиции идут по возрастанию productId: встречные заказы не попадут во взаимную блокировку
        for (item in items) {
            if (racy) {
                // Дефект: между проверкой остатка и списанием успевает вклиниться другой заказ
                if (stock.current(item.productId) < item.quantity) throw insufficientStock(item.name)
                Thread.sleep(properties.lab.raceWindow)
                stock.takeUnchecked(item.productId, item.quantity)
            } else if (!stock.take(item.productId, item.quantity)) {
                throw insufficientStock(item.name)
            }
        }
    }

    private fun isForgotten(record: IdempotencyRecord): Boolean =
        lab.isFaultOn(ShopFaults.IDEMPOTENCY_TTL) &&
            record.createdAt.plus(properties.lab.idempotencyFaultTtl).isBefore(OffsetDateTime.now())

    private fun recordEvidence(items: List<CartItem>, coupon: Coupon?, totals: Totals, repeatedKey: Boolean) {
        if (coupon != null && coupon.isExpired() && totals.discount > BigDecimal.ZERO) {
            lab.recordAfterCommit(EvidenceType.EXPIRED_COUPON_ORDER)
        }
        if (totals.total <= BigDecimal.ZERO) lab.recordAfterCommit(EvidenceType.NON_POSITIVE_TOTAL)
        if (repeatedKey) lab.recordAfterCommit(EvidenceType.DUPLICATE_BY_KEY)
        if (items.any { stock.current(it.productId) < 0 }) lab.recordAfterCommit(EvidenceType.OVERSOLD)
    }

    private fun recalculated(order: Order): OrderDetails {
        val items = orders.itemsAtCurrentPrices(order.id)
        val subtotal = items.fold(BigDecimal("0.00")) { sum, item -> sum + item.lineTotal }
        return OrderDetails(order.copy(subtotal = subtotal, total = subtotal - order.discount + order.deliveryFee), items)
    }

    private fun details(order: Order) = OrderDetails(order, orders.items(order.id))

    private fun ownForUpdate(user: User, orderId: Long): Order =
        orders.findForUpdate(orderId)?.takeIf { it.userId == user.id } ?: throw orderNotFound(orderId)

    private fun orderNotFound(id: Long) = notFound("ORDER_NOT_FOUND", "Заказ $id не найден")

    private fun invalidTransition(from: OrderStatus, to: OrderStatus) =
        conflict("INVALID_STATUS_TRANSITION", "Переход из $from в $to невозможен")

    private companion object {
        const val ACCEPTED_CARD = "4242424242424242"
    }
}
