package qa.shop.catalog

import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.Digits
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import org.springframework.dao.DuplicateKeyException
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import qa.lab.core.FlagName
import qa.lab.core.LabBus
import qa.lab.core.SecurityFaults
import qa.lab.core.ShopFaults
import qa.lab.core.list
import qa.lab.core.one
import qa.lab.core.oneOrNull
import qa.shop.common.ApiException
import qa.shop.common.DebugDumpException
import qa.shop.common.PageResponse
import qa.shop.common.badRequest
import qa.shop.common.conflict
import qa.shop.common.notFound
import qa.shop.config.LoadFaults
import qa.shop.config.Secured
import java.math.BigDecimal
import java.net.URI

data class Product(
    val id: Long,
    val sku: String,
    val name: String,
    val description: String,
    val category: String,
    val price: BigDecimal,
    val stock: Int,
    val active: Boolean,
    val version: Int,
) {
    fun etag() = "\"v$version\""
}

data class ProductResponse(
    val id: Long,
    val sku: String,
    val name: String,
    val description: String,
    val category: String,
    val price: BigDecimal,
    val stock: Int,
) {
    constructor(p: Product) : this(p.id, p.sku, p.name, p.description, p.category, p.price, p.stock)
}

data class ProductRequest(
    @field:NotBlank(message = "Укажите артикул")
    @field:Size(max = 40, message = "Артикул длиннее 40 символов")
    val sku: String?,

    @field:NotBlank(message = "Укажите название")
    @field:Size(max = 200, message = "Название длиннее 200 символов")
    val name: String?,

    @field:Size(max = 2000, message = "Описание длиннее 2000 символов")
    val description: String? = null,

    @field:NotBlank(message = "Укажите категорию")
    val category: String?,

    @field:NotNull(message = "Укажите цену")
    @field:DecimalMin(value = "0.01", message = "Цена должна быть не меньше 0.01")
    @field:Digits(integer = 8, fraction = 2, message = "Цена — не больше двух знаков после запятой")
    val price: BigDecimal?,

    @field:NotNull(message = "Укажите остаток")
    @field:Min(value = 0, message = "Остаток не может быть отрицательным")
    val stock: Int?,
)

enum class SortField(val column: String) {
    ID("id"), PRICE("price"),

    /** Порядок по кодам символов, чтобы не зависеть от локали базы. */
    NAME("name COLLATE \"C\"")
}

data class Sort(val field: SortField, val descending: Boolean) {
    companion object {
        fun parse(value: String): Sort? {
            val parts = value.split(",")
            val field = SortField.entries.find { it.name.lowercase() == parts[0] } ?: return null
            return when (parts.drop(1)) {
                emptyList<String>(), listOf("asc") -> Sort(field, false)
                listOf("desc") -> Sort(field, true)
                else -> null
            }
        }
    }
}

data class ProductFilter(val query: String?, val category: String?, val minPrice: BigDecimal?, val maxPrice: BigDecimal?)

@Repository
class ProductRepository(private val jdbc: JdbcClient, private val lab: LabBus, transactions: PlatformTransactionManager) {

    /** Для дефекта с инъекцией: читать чужое можно, а испортить стенд или надолго занять базу — нет. */
    private val readOnly = TransactionTemplate(transactions).apply {
        isReadOnly = true
        timeout = 5
    }

    fun search(filter: ProductFilter, sort: Sort, page: Int, size: Int): PageResponse<Product> {
        // Дефект: категория вклеивается в текст запроса
        if (filter.category == null || !lab.isFaultOn(SecurityFaults.SQL_INJECTION)) return search(filter, sort, page, size, "category = :category")
        // Драйвер выполняет несколько команд через точку с запятой, и вторая вышла бы из режима «только чтение»
        if (';' in filter.category) throw IllegalArgumentException("Несколько команд в одном запросе")
        return checkNotNull(readOnly.execute { search(filter, sort, page, size, "category = '${filter.category}'") })
    }

    private fun search(filter: ProductFilter, sort: Sort, page: Int, size: Int, categoryCondition: String): PageResponse<Product> {
        val params = mutableMapOf<String, Any>()
        val conditions = mutableListOf("active")

        filter.query?.let {
            // position, а не LIKE: символы % и _ в поиске должны оставаться обычными символами
            conditions += "(position(lower(:q) IN lower(name)) > 0 OR position(lower(:q) IN lower(description)) > 0)"
            params["q"] = it
        }
        filter.category?.let {
            conditions += categoryCondition
            params["category"] = it
        }
        val strict = lab.isFaultOn(ShopFaults.PRICE_BOUNDARY)
        filter.minPrice?.let {
            conditions += "price >= :minPrice"
            params["minPrice"] = it
        }
        filter.maxPrice?.let {
            conditions += if (strict) "price < :maxPrice" else "price <= :maxPrice"
            params["maxPrice"] = it
        }
        val where = conditions.joinToString(" AND ")
        val total = jdbc.sql("SELECT count(*) FROM (SELECT * FROM products WHERE $where\n) found").params(params).one<Long>()

        val column =
            if (sort.field == SortField.PRICE && lab.isFaultOn(ShopFaults.SORT_AS_TEXT)) "price::text COLLATE \"C\""
            else sort.field.column
        val direction = if (sort.descending) "DESC" else "ASC"
        var offset = page.toLong() * size
        if (page > 0 && lab.isFaultOn(ShopFaults.PAGINATION_GAP)) offset += 1

        val content = jdbc.sql("SELECT * FROM products WHERE $where\nORDER BY $column $direction, id LIMIT :limit OFFSET :offset")
            .params(params).param("limit", size).param("offset", offset)
            .list<Product>()
        return PageResponse.of(content, page, size, total)
    }

    fun findActive(id: Long): Product? =
        jdbc.sql("SELECT * FROM products WHERE id = :id AND active").param("id", id)
            .oneOrNull<Product>()

    fun findActiveBySku(sku: String): Product? =
        jdbc.sql("SELECT * FROM products WHERE sku = :sku AND active").param("sku", sku)
            .oneOrNull<Product>()

    fun categories(): List<String> =
        jdbc.sql("SELECT DISTINCT category FROM products WHERE active ORDER BY category")
            .list<String>()

    fun insert(r: ProductRequest): Long =
        jdbc.sql(
            """
            INSERT INTO products (sku, name, description, category, price, stock)
            VALUES (:sku, :name, :description, :category, :price, :stock) RETURNING id
            """
        ).params(r.toParams()).one<Long>()

    /** @return false, если с момента чтения товар успел измениться */
    fun update(id: Long, expectedVersion: Int, r: ProductRequest): Boolean =
        jdbc.sql(
            """
            UPDATE products
               SET sku = :sku, name = :name, description = :description, category = :category,
                   price = :price, stock = :stock, version = version + 1
             WHERE id = :id AND active AND version = :version
            """
        ).params(r.toParams()).param("id", id).param("version", expectedVersion).update() == 1

    fun deactivate(id: Long): Boolean =
        jdbc.sql("UPDATE products SET active = FALSE, version = version + 1 WHERE id = :id AND active")
            .param("id", id).update() == 1

    private fun ProductRequest.toParams(): Map<String, Any?> = mapOf(
        "sku" to sku, "name" to name, "description" to description.orEmpty(),
        "category" to category, "price" to price, "stock" to stock,
    )
}

@Service
class CatalogService(private val products: ProductRepository, private val lab: LabBus, private val load: LoadFaults) {

    fun search(filter: ProductFilter, sortParam: String, page: Int, size: Int): PageResponse<Product> {
        val sort = Sort.parse(sortParam) ?: throw badSort(sortParam)
        if (filter.minPrice != null && filter.maxPrice != null && filter.minPrice > filter.maxPrice) {
            throw badRequest("VALIDATION_ERROR", "minPrice больше maxPrice")
        }
        load.slowDown()
        return products.search(filter, sort, page, size)
    }

    fun get(id: Long): Product = products.findActive(id) ?: throw productNotFound(id)

    fun categories(): List<String> = products.categories()

    fun create(request: ProductRequest): Product = uniqueSku { get(products.insert(request)) }

    fun update(id: Long, ifMatch: String?, request: ProductRequest): Product {
        val current = get(id)
        if (ifMatch == null) {
            throw ApiException(HttpStatus.PRECONDITION_REQUIRED, "IF_MATCH_REQUIRED", "Передайте заголовок If-Match с ETag товара")
        }
        val matches = ifMatch == "*" || ifMatch == current.etag()
        if (!matches && !lab.isFaultOn(ShopFaults.LOST_UPDATE)) throw versionMismatch()

        val updated = uniqueSku { products.update(id, current.version, request) }
        if (!updated) throw versionMismatch()
        return get(id)
    }

    fun delete(id: Long) {
        if (!products.deactivate(id)) throw productNotFound(id)
    }

    private fun badSort(value: String): Exception {
        if (lab.isFaultOn(ShopFaults.ERROR_LEAK)) {
            return DebugDumpException(
                "bad SQL grammar [SELECT * FROM products WHERE active ORDER BY $value]: column does not exist",
                mapOf(
                    "db.url" to "jdbc:postgresql://postgres:5432/shop",
                    "db.user" to "shop",
                    "payment.apiKey" to (lab.flag(FlagName.ERROR_LEAK) ?: "sk_test_0000000000"),
                    "build" to "shop-0.1.0 (debug=true)",
                ),
            )
        }
        return badRequest("VALIDATION_ERROR", "Сортировка возможна по id, price или name, направление — asc или desc")
    }

    private fun <T> uniqueSku(block: () -> T): T = try {
        block()
    } catch (_: DuplicateKeyException) {
        throw conflict("SKU_TAKEN", "Товар с таким артикулом уже есть")
    }

    private fun versionMismatch() =
        ApiException(HttpStatus.PRECONDITION_FAILED, "VERSION_MISMATCH", "Товар изменился, получите свежий ETag")
}

fun productNotFound(id: Long) = notFound("PRODUCT_NOT_FOUND", "Товар $id не найден")

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Каталог")
class CatalogController(private val service: CatalogService, private val load: LoadFaults) {

    @GetMapping("/products")
    fun search(
        @Parameter(description = "Поиск по названию и описанию") @RequestParam(required = false) q: String?,
        @RequestParam(required = false) category: String?,
        @RequestParam(required = false) minPrice: BigDecimal?,
        @RequestParam(required = false) maxPrice: BigDecimal?,
        @Parameter(description = "id, price или name; направление через запятую: price,desc")
        @RequestParam(defaultValue = "id") sort: String,
        @RequestParam(defaultValue = "0") @Min(value = 0, message = "Номер страницы — от 0") page: Int,
        @RequestParam(defaultValue = "20")
        @Min(value = 1, message = "Размер страницы — от 1 до 100")
        @Max(value = 100, message = "Размер страницы — от 1 до 100")
        size: Int,
    ): PageResponse<ProductResponse> {
        val result = service.search(ProductFilter(q, category, minPrice, maxPrice), sort, page, size)
        return PageResponse(result.content.map(::ProductResponse), result.page, result.size, result.totalElements, result.totalPages)
    }

    @GetMapping("/products/{id}")
    fun get(@PathVariable id: Long): ResponseEntity<ProductResponse> {
        load.queueForProduct()
        return withEtag(service.get(id))
    }

    @GetMapping("/categories")
    fun categories(): List<String> = service.categories()

    @PostMapping("/products")
    @Secured
    fun create(@Valid @RequestBody request: ProductRequest): ResponseEntity<ProductResponse> {
        val product = service.create(request)
        return ResponseEntity.created(URI("/api/v1/products/${product.id}")).eTag(product.etag()).body(ProductResponse(product))
    }

    @PutMapping("/products/{id}")
    @Secured
    fun update(
        @PathVariable id: Long,
        @RequestHeader(HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Valid @RequestBody request: ProductRequest,
    ): ResponseEntity<ProductResponse> = withEtag(service.update(id, ifMatch, request))

    @DeleteMapping("/products/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Secured
    fun delete(@PathVariable id: Long) = service.delete(id)

    private fun withEtag(product: Product) = ResponseEntity.ok().eTag(product.etag()).body(ProductResponse(product))
}
