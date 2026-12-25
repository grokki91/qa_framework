package qa.shop.graphql

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import qa.lab.core.LabBus
import qa.lab.core.ProtocolFaults
import qa.lab.core.list
import qa.lab.core.one
import qa.shop.catalog.Product
import qa.shop.common.badRequest
import qa.shop.orders.Order
import qa.shop.orders.OrderItem
import java.math.BigDecimal
import java.util.Base64
import java.util.UUID

enum class ProductSort { ID, PRICE }

/** Место последнего показанного товара. Для клиента это непрозрачная строка. */
data class Cursor(val sort: ProductSort, val price: BigDecimal, val id: Long) {

    fun encode(): String = Base64.getUrlEncoder().withoutPadding().encodeToString("$sort:$price:$id".toByteArray())

    companion object {
        fun decode(value: String, sort: ProductSort): Cursor {
            val cursor = runCatching {
                val (name, price, id) = String(Base64.getUrlDecoder().decode(value)).split(":")
                Cursor(ProductSort.valueOf(name), price.toBigDecimal(), id.toLong())
            }.getOrNull()
            if (cursor?.sort != sort) throw badRequest("VALIDATION_ERROR", "Курсор after не подходит к этому запросу")
            return cursor
        }
    }
}

data class PageInfo(val hasNextPage: Boolean, val endCursor: String?)

data class ProductConnection(val nodes: List<Product>, val pageInfo: PageInfo, val totalCount: Int)

data class Review(val id: Long, val productId: Long, val userId: UUID, val rating: Int, val text: String)

data class Customer(val id: UUID, val name: String, val email: String)

/** Выборки для графа. Каждая принимает сразу все ключи, поэтому их число не зависит от размера списка. */
@Repository
class GraphStore(private val jdbc: JdbcClient, private val lab: LabBus) {

    private data class OrderItemRow(val orderId: Long, val productId: Long, val name: String, val unitPrice: BigDecimal, val quantity: Int)

    fun products(graph: GraphRequest, category: String?, sort: ProductSort, after: Cursor?, first: Int): ProductConnection {
        val params = mutableMapOf<String, Any>()
        var where = "active"
        category?.let {
            where += " AND category = :category"
            params["category"] = it
        }
        val total = counted(graph) { jdbc.sql("SELECT count(*) FROM products WHERE $where").params(params).one<Int>() }

        after?.let {
            params["id"] = it.id
            where += when {
                sort == ProductSort.ID -> " AND id > :id"
                // Дефект: товары с той же ценой, что у последнего показанного, считаются уже показанными
                lab.isFaultOn(ProtocolFaults.CURSOR_TIES) -> " AND price > :price"
                else -> " AND (price, id) > (:price, :id)"
            }
            params["price"] = it.price
        }
        val order = if (sort == ProductSort.PRICE) "price, id" else "id"
        val found = counted(graph) {
            jdbc.sql("SELECT * FROM products WHERE $where ORDER BY $order LIMIT :limit")
                .params(params).param("limit", first + 1).list<Product>()
        }
        val nodes = found.take(first)
        val end = nodes.lastOrNull()?.let { Cursor(sort, it.price, it.id).encode() }
        return ProductConnection(nodes, PageInfo(found.size > first, end), total)
    }

    fun productsById(graph: GraphRequest, ids: Set<Long>): Map<Long, Product> = counted(graph) {
        jdbc.sql("SELECT * FROM products WHERE id IN (:ids)").param("ids", ids).list<Product>().associateBy { it.id }
    }

    fun reviews(graph: GraphRequest, productIds: Set<Long>): Map<Long, List<Review>> = counted(graph) {
        jdbc.sql("SELECT * FROM reviews WHERE product_id IN (:ids) ORDER BY id").param("ids", productIds)
            .list<Review>().groupBy { it.productId }
    }

    fun customers(graph: GraphRequest, ids: Set<UUID>): Map<UUID, Customer> = counted(graph) {
        jdbc.sql("SELECT id, name, email FROM users WHERE id IN (:ids)").param("ids", ids).list<Customer>().associateBy { it.id }
    }

    fun orders(graph: GraphRequest, customerIds: Set<UUID>): Map<UUID, List<Order>> = counted(graph) {
        jdbc.sql("SELECT * FROM orders WHERE user_id IN (:ids) ORDER BY id DESC").param("ids", customerIds)
            .list<Order>().groupBy { it.userId }
    }

    fun orderItems(graph: GraphRequest, orderIds: Set<Long>): Map<Long, List<OrderItem>> = counted(graph) {
        jdbc.sql("SELECT order_id, product_id, name, unit_price, quantity FROM order_items WHERE order_id IN (:ids) ORDER BY product_id")
            .param("ids", orderIds).list<OrderItemRow>()
            .groupBy({ it.orderId }) { OrderItem(it.productId, it.name, it.unitPrice, it.quantity) }
    }

    private fun <T> counted(graph: GraphRequest, select: () -> T): T {
        graph.dbQueries.incrementAndGet()
        return select()
    }
}
