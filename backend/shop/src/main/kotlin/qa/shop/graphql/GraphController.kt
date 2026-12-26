package qa.shop.graphql

import org.springframework.graphql.data.method.annotation.Argument
import org.springframework.graphql.data.method.annotation.BatchMapping
import org.springframework.graphql.data.method.annotation.ContextValue
import org.springframework.graphql.data.method.annotation.MutationMapping
import org.springframework.graphql.data.method.annotation.QueryMapping
import org.springframework.graphql.data.method.annotation.SchemaMapping
import org.springframework.stereotype.Controller
import qa.lab.core.LabBus
import qa.lab.core.ProtocolFaults
import qa.shop.cart.CartResponse
import qa.shop.cart.CartService
import qa.shop.catalog.CatalogService
import qa.shop.catalog.Product
import qa.shop.common.ApiException
import qa.shop.common.badRequest
import qa.shop.orders.Order
import qa.shop.orders.OrderItem
import qa.shop.orders.OrderService

/** Витрина: тот же магазин, но клиент сам выбирает поля и ходит по связям. */
@Controller
class GraphController(
    private val store: GraphStore,
    private val catalog: CatalogService,
    private val carts: CartService,
    private val orders: OrderService,
    private val lab: LabBus,
) {
    @QueryMapping
    fun products(
        @Argument first: Int, @Argument after: String?, @Argument sort: ProductSort, @Argument category: String?,
        @ContextValue(GraphRequest.KEY) graph: GraphRequest,
    ): ProductConnection {
        if (first !in 1..MAX_PAGE) throw badRequest("VALIDATION_ERROR", "first — от 1 до $MAX_PAGE")
        return store.products(graph, category, sort, after?.let { Cursor.decode(it, sort) }, first)
    }

    @QueryMapping
    fun product(@Argument id: Long): Product = catalog.get(id)

    @QueryMapping
    fun me(@ContextValue(GraphRequest.KEY) graph: GraphRequest): Customer = graph.requireUser().let { Customer(it.id, it.name, it.email) }

    @QueryMapping
    fun order(@Argument id: Long, @ContextValue(GraphRequest.KEY) graph: GraphRequest): Order = orders.get(graph.requireUser(), id).order

    @MutationMapping
    fun addToCart(
        @Argument productId: Long, @Argument quantity: Int, @ContextValue(GraphRequest.KEY) graph: GraphRequest,
    ): CartResponse {
        val user = graph.requireUser()
        return try {
            carts.add(user.id, productId, quantity)
        } catch (e: ApiException) {
            // Дефект: клиент получает корзину и думает, что товар добавлен
            if (lab.isFaultOn(ProtocolFaults.SILENT_MUTATION)) carts.view(user.id) else throw e
        }
    }

    @MutationMapping
    fun placeOrder(
        @Argument address: String, @Argument comment: String?, @ContextValue(GraphRequest.KEY) graph: GraphRequest,
    ): Order {
        val user = graph.requireUser()
        if (address.isBlank() || address.length > 300) throw badRequest("VALIDATION_ERROR", "Адрес — от 1 до 300 символов")
        if (comment != null && comment.length > 500) throw badRequest("VALIDATION_ERROR", "Комментарий длиннее 500 символов")
        return orders.place(user, address, comment, idempotencyKey = null).details.order
    }

    @BatchMapping(typeName = "Product", field = "reviews")
    fun reviews(products: List<Product>, @ContextValue(GraphRequest.KEY) graph: GraphRequest): Map<Product, List<Review>> {
        val ids = products.map { it.id }.toSet()
        val found =
            if (lab.isFaultOn(ProtocolFaults.N_PLUS_ONE)) ids.map { store.reviews(graph, setOf(it)) }.fold(emptyMap()) { all, one -> all + one }
            else store.reviews(graph, ids)
        return products.associateWith { found[it.id].orEmpty() }
    }

    @BatchMapping(typeName = "Review", field = "product")
    fun reviewedProduct(reviews: List<Review>, @ContextValue(GraphRequest.KEY) graph: GraphRequest): Map<Review, Product> {
        val found = store.productsById(graph, reviews.map { it.productId }.toSet())
        return reviews.associateWith { found.getValue(it.productId) }
    }

    @BatchMapping(typeName = "Review", field = "author")
    fun author(reviews: List<Review>, @ContextValue(GraphRequest.KEY) graph: GraphRequest): Map<Review, Customer> {
        val found = store.customers(graph, reviews.map { it.userId }.toSet())
        return reviews.associateWith { found.getValue(it.userId) }
    }

    @SchemaMapping(typeName = "Customer", field = "email")
    fun email(customer: Customer, @ContextValue(GraphRequest.KEY) graph: GraphRequest): String? =
        customer.email.takeIf { customer.id == graph.user?.id }

    /** До чужого профиля легко дойти через отзыв, поэтому доступ проверяется здесь, а не на входе в граф. */
    @BatchMapping(typeName = "Customer", field = "orders")
    fun customerOrders(customers: List<Customer>, @ContextValue(GraphRequest.KEY) graph: GraphRequest): Map<Customer, List<Order>> {
        val open = lab.isFaultOn(ProtocolFaults.NESTED_ORDERS)
        val visible = customers.filter { open || it.id == graph.user?.id }
        if (visible.isEmpty()) return emptyMap()
        val found = store.orders(graph, visible.map { it.id }.toSet())
        return visible.associateWith { found[it.id].orEmpty() }
    }

    @BatchMapping(typeName = "Order", field = "items")
    fun items(orders: List<Order>, @ContextValue(GraphRequest.KEY) graph: GraphRequest): Map<Order, List<OrderItem>> {
        val found = store.orderItems(graph, orders.map { it.id }.toSet())
        return orders.associateWith { found[it.id].orEmpty() }
    }

    private companion object {
        const val MAX_PAGE = 50
    }
}
