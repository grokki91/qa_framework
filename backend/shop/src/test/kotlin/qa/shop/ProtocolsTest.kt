package qa.shop

import io.grpc.ManagedChannel
import io.grpc.ManagedChannelBuilder
import io.grpc.Metadata
import io.grpc.Status
import io.grpc.StatusRuntimeException
import io.grpc.health.v1.HealthCheckRequest
import io.grpc.health.v1.HealthCheckResponse
import io.grpc.health.v1.HealthGrpc
import io.grpc.reflection.v1.ServerReflectionGrpc
import io.grpc.reflection.v1.ServerReflectionRequest
import io.grpc.reflection.v1.ServerReflectionResponse
import io.grpc.stub.MetadataUtils
import io.grpc.stub.StreamObserver
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.awaitility.Awaitility.await
import org.awaitility.core.ConditionTimeoutException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.io.ClassPathResource
import org.springframework.grpc.server.lifecycle.GrpcServerLifecycle
import org.w3c.dom.Element
import org.w3c.dom.Node
import qa.lab.core.EvidenceType
import qa.lab.core.FlagName
import qa.lab.core.ProtocolFaults
import qa.polygon.warehouse.v1.GetStockRequest
import qa.polygon.warehouse.v1.ReleaseRequest
import qa.polygon.warehouse.v1.ReservationStatus
import qa.polygon.warehouse.v1.ReserveRequest
import qa.polygon.warehouse.v1.Stock
import qa.polygon.warehouse.v1.WarehouseGrpc
import qa.polygon.warehouse.v1.WatchStockRequest
import qa.shop.lab.StandReset
import tools.jackson.databind.JsonNode
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.validation.SchemaFactory

/** Осторожно, спойлеры: эталонные проверки GraphQL, SOAP и gRPC. */
class ProtocolsTest : ShopTestBase() {

    @Autowired lateinit var stand: StandReset
    @Autowired lateinit var grpc: GrpcServerLifecycle

    private val channels = mutableListOf<ManagedChannel>()

    @AfterEach
    fun closeChannels() {
        channels.forEach { it.shutdownNow() }
        channels.clear()
    }

    private fun newWorld(faults: Set<String> = emptySet()) {
        lab.setActiveFaults(emptySet())
        lab.startNewWorld()
        stand.reset()
        lab.drainEvidence()
        lab.setActiveFaults(faults)
    }

    private val probes: Map<String, () -> Unit> = mapOf(
        ProtocolFaults.CURSOR_TIES to {
            // Две кружки стоят одинаково, а страница кончается ровно между ними
            assertThat(allPages("PRICE", 5)).hasSize(24).doesNotHaveDuplicates()
        },
        ProtocolFaults.NESTED_ORDERS to {
            val authors = buyer().graph("{ product(id: 1) { reviews { author { name email orders { comment } } } } }")
                .data["product"]["reviews"].values().map { it["author"] }
            assertThat(authors.single()["name"].stringValue()).isEqualTo("Анна Соседова")
            assertThat(authors.single()["orders"].isNull).isTrue()
            assertThat(authors.single()["email"].isNull).isTrue()
        },
        ProtocolFaults.NO_DEPTH_LIMIT to {
            assertThat(api.graph(deepQuery(4)).code).isEqualTo("QUERY_TOO_DEEP")
        },
        ProtocolFaults.N_PLUS_ONE to {
            val counts = listOf(2, 20).map { api.graph("{ products(first: $it) { nodes { reviews { text } } } }").dbQueries }
            assertThat(counts[0]).isEqualTo(counts[1])
        },
        ProtocolFaults.SILENT_MUTATION to {
            val result = api.newCustomer().graph("mutation { addToCart(productId: 24, quantity: 2) { total } }")
            assertThat(result.code).isEqualTo("INSUFFICIENT_STOCK")
        },
        ProtocolFaults.VAT_ON_TOP to {
            // 4990 вместе с налогом: 4990 × 20 / 120
            assertThat(staff().invoice(2).ok()["vat"]).isEqualTo("831.67")
        },
        ProtocolFaults.REFUND_EXCEEDS_TOTAL to {
            staff().refund(2, "3000.00").ok()
            assertThat(staff().refund(2, "3000.00").code).isEqualTo("REFUND_EXCEEDS_TOTAL")
        },
        ProtocolFaults.REFUND_DUPLICATE to {
            val id = UUID.randomUUID().toString()
            val first = staff().refund(2, "100.00", id).ok()
            val second = staff().refund(2, "100.00", id).ok()
            assertThat(second).isEqualTo(first).containsEntry("refundedTotal", "100.00").containsEntry("remaining", "4890.00")
        },
        ProtocolFaults.SCHEMA_NOT_CHECKED to {
            assertThat(staff().refund(2, "-100.00").code).isEqualTo("SCHEMA_VIOLATION")
        },
        ProtocolFaults.WRONG_STATUS to {
            assertThat(statusOf { warehouse().reserve(reserve("LTD-9001", 2)) }).isEqualTo(Status.Code.FAILED_PRECONDITION)
        },
        ProtocolFaults.RESERVE_NEVER_EXPIRES to {
            warehouse().reserve(reserve("EL-1003", 5, ttl = 1))
            await().atMost(WAIT).untilAsserted { assertThat(available("EL-1003")).isEqualTo(60) }
        },
        ProtocolFaults.DOUBLE_RELEASE to {
            val id = warehouse().reserve(reserve("EL-1003", 5)).reservationId
            repeat(2) { assertThat(warehouse().release(release(id)).status).isEqualTo(ReservationStatus.RESERVATION_STATUS_RELEASED) }
            assertThat(available("EL-1003")).isEqualTo(60)
        },
        ProtocolFaults.WATCH_DECREASE_ONLY to {
            val watch = Watch().also { warehouseAsync().watchStock(watch("EL-1003"), it) }
            watch.awaitValues(60)
            val id = warehouse().reserve(reserve("EL-1003", 5)).reservationId
            watch.awaitValues(60, 55)
            warehouse().release(release(id))
            watch.awaitValues(60, 55, 60)
        },
        ProtocolFaults.WATCH_OPEN_ACCESS to {
            val customer = warehouse(BUYER)
            assertThat(statusOf { customer.watchStock(watch("EL-1003")).next() }).isEqualTo(Status.Code.PERMISSION_DENIED)
        },
    )

    @Test
    fun `у каждого дефекта есть эталонная проверка`() {
        assertThat(probes.keys).isEqualTo(ProtocolFaults.ALL)
    }

    @TestFactory
    fun `исправная версия проходит все проверки`() = probes.map { (fault, probe) ->
        DynamicTest.dynamicTest(fault) {
            newWorld()
            probe()
        }
    }

    @TestFactory
    fun `каждый дефект ловится своей проверкой и только ею`() = probes.keys.map { active ->
        DynamicTest.dynamicTest(active) {
            newWorld(setOf(active))
            assertThatThrownBy { probes.getValue(active)() }.isInstanceOfAny(
                AssertionError::class.java, ConditionTimeoutException::class.java, IllegalStateException::class.java,
            )
            for ((other, probe) in probes) {
                if (other == active) continue
                newWorld(setOf(active))
                try {
                    probe()
                } catch (e: Throwable) {
                    throw AssertionError("Дефект $active сломал чужую проверку $other", e)
                }
            }
        }
    }

    // --- GraphQL ---------------------------------------------------------------

    @Test
    fun `курсор обходит каталог при любой сортировке и размере страницы`() {
        for (sort in listOf("ID", "PRICE")) for (first in listOf(1, 7, 50)) {
            assertThat(allPages(sort, first)).describedAs("$sort по $first").hasSize(24).doesNotHaveDuplicates()
        }
        val cursor = api.graph("{ products(first: 1) { pageInfo { endCursor } } }").data["products"]["pageInfo"]["endCursor"].stringValue()
        assertThat(api.graph("""{ products(after: "$cursor", sort: PRICE) { totalCount } }""").code).isEqualTo("VALIDATION_ERROR")
        assertThat(api.graph("""{ products(after: "???") { totalCount } }""").code).isEqualTo("VALIDATION_ERROR")
        assertThat(api.graph("{ products(first: 51) { totalCount } }").code).isEqualTo("VALIDATION_ERROR")
    }

    @Test
    fun `ошибка одного поля не мешает соседним`() {
        val result = api.graph("""{ good: product(id: 3) { name price } bad: product(id: 7) { name } worse: product(id: "abc") { name } }""")
        assertThat(result.data["good"]["price"].decimalValue()).isEqualByComparingTo("1990.00")
        assertThat(result.data["bad"].isNull).isTrue()
        assertThat(result.errors.associate { it["path"][0].stringValue() to it["extensions"]["code"].stringValue() })
            .isEqualTo(mapOf("bad" to "PRODUCT_NOT_FOUND", "worse" to "VALIDATION_ERROR"))
    }

    @Test
    fun `закрытые поля требуют токен, чужой заказ не виден`() {
        for (query in listOf("{ me { name } }", "{ order(id: 1) { id } }", "mutation { addToCart(productId: 3, quantity: 1) { total } }")) {
            assertThat(api.graph(query).code).isEqualTo("UNAUTHORIZED")
        }
        assertThat(buyer().graph("{ order(id: 2) { id } }").code).isEqualTo("ORDER_NOT_FOUND")
        val me = buyer().graph("{ me { email orders { id items { name } } } }").data["me"]
        assertThat(me["email"].stringValue()).isEqualTo("buyer@qa.local")
        assertThat(me["orders"].values().map { it["id"].stringValue() }).containsExactly("3", "1")
        assertThat(me["orders"][0]["items"][0]["name"].stringValue()).isEqualTo("Кабель USB-C")
    }

    @Test
    fun `заказ через GraphQL виден в REST`() {
        val me = api.newCustomer()
        val cart = me.graph("mutation { addToCart(productId: 3, quantity: 2) { total items { quantity } } }").data["addToCart"]
        assertThat(cart["total"].decimalValue()).isEqualByComparingTo("3980.00")
        assertThat(me.graph("""mutation { placeOrder(address: " ") { id } }""").code).isEqualTo("VALIDATION_ERROR")
        val order = me.graph("""mutation { placeOrder(address: "Москва") { id status total } }""").data["placeOrder"]
        assertThat(me.get("/api/v1/orders/${order["id"].stringValue()}").ok().body["total"].decimalValue()).isEqualByComparingTo("3980.00")
    }

    @Test
    fun `лимит глубины пропускает обычные запросы и запрос схемы`() {
        assertThat(buyer().graph("{ products { nodes { reviews { author { orders { items { name } } } } } } }").errors).isEmpty()
        val type = generateSequence("kind") { "kind ofType { $it }" }.elementAt(7)
        assertThat(api.graph("{ __schema { types { fields { args { type { $type } } } } } }").errors).isEmpty()

        lab.setActiveFaults(setOf(ProtocolFaults.NO_DEPTH_LIMIT))
        api.graph(deepQuery(1))
        assertThat(lab.drainEvidence()).isEmpty()
        assertThat(api.graph(deepQuery(4)).errors).isEmpty()
        assertThat(lab.drainEvidence()).containsExactly(EvidenceType.DEEP_QUERY)
    }

    @Test
    fun `флаг лежит в заказе Анны и виден только из-за дефекта`() {
        lab.setFlags(mapOf(FlagName.GRAPH_WALK to "QA{test}"))
        seeder.reset()
        val query = "{ product(id: 1) { reviews { author { orders { comment } } } } }"
        assertThat(api.loggedIn(ADMIN).graph(query).text).doesNotContain("QA{")
        lab.setActiveFaults(setOf(ProtocolFaults.NESTED_ORDERS))
        assertThat(api.graph(query).text).contains("QA{test}")
    }

    // --- SOAP ------------------------------------------------------------------

    @Test
    fun `WSDL открыт и указывает на этот сервер`() {
        val wsdl = api.get("/ws/billing.wsdl").ok().text
        assertThat(wsdl).contains("GetInvoice", "Refund", "http://localhost:$port/ws")
        val operations = Regex("<wsdl:operation name=\"(\\w+)\"").findAll(wsdl).map { it.groupValues[1] }.toSet()
        assertThat(operations).containsExactlyInAnyOrder("GetInvoice", "Refund")
    }

    @Test
    fun `счёт соответствует схеме и заказу`() {
        val invoice = staff().invoice(3).ok()
        assertThat(invoice).containsEntry("number", "INV-000003").containsEntry("orderStatus", "SHIPPED")
            .containsEntry("total", "1298.00").containsEntry("deliveryFee", "299.00").containsEntry("vat", "216.33").containsEntry("refunded", "0.00")
        assertThat(staff().invoice(999).code).isEqualTo("ORDER_NOT_FOUND")
    }

    @Test
    fun `бухгалтерия пускает только сотрудников`() {
        assertThat(api.invoice(2).code).isEqualTo("UNAUTHORIZED")
        assertThat(buyer().invoice(1).code).isEqualTo("FORBIDDEN")
        assertThat(buyer().refund(1, "-1").code).describedAs("права важнее схемы").isEqualTo("FORBIDDEN")
    }

    @Test
    fun `возврат проверяет сумму, статус и повтор`() {
        assertThat(staff().refund(2, "4990.01").code).isEqualTo("REFUND_EXCEEDS_TOTAL")
        assertThat(staff().refund(2, "4990.00", "r-1").ok()).containsEntry("remaining", "0.00")
        assertThat(staff().refund(2, "10.00", "r-1").code).isEqualTo("REQUEST_ID_REUSED")
        assertThat(staff().refund(3, "4990.00", "r-1").code).isEqualTo("REQUEST_ID_REUSED")
        assertThat(staff().refund(2, "1.005").code).isEqualTo("SCHEMA_VIOLATION")

        val me = api.newCustomer()
        me.addToCart(3).ok()
        val unpaid = me.placeOrder().ok(201).body["id"].longValue()
        assertThat(staff().refund(unpaid, "1.00").code).isEqualTo("ORDER_NOT_PAID")
        assertThat(lab.drainEvidence()).isEmpty()
    }

    @Test
    fun `лишний возврат оставляет след`() {
        lab.setActiveFaults(setOf(ProtocolFaults.REFUND_EXCEEDS_TOTAL))
        staff().refund(2, "3000.00").ok()
        assertThat(lab.drainEvidence()).isEmpty()
        staff().refund(2, "3000.00").ok()
        assertThat(lab.drainEvidence()).containsExactly(EvidenceType.OVER_REFUNDED)
    }

    // --- gRPC ------------------------------------------------------------------

    @Test
    fun `склад пускает только сотрудников, а проверка состояния открыта`() {
        assertThat(statusOf { warehouse(null).getStock(stockOf("EL-1003")) }).isEqualTo(Status.Code.UNAUTHENTICATED)
        assertThat(statusOf { warehouse(BUYER).getStock(stockOf("EL-1003")) }).isEqualTo(Status.Code.PERMISSION_DENIED)
        assertThat(HealthGrpc.newBlockingStub(channel()).check(HealthCheckRequest.getDefaultInstance()).status)
            .isEqualTo(HealthCheckResponse.ServingStatus.SERVING)
    }

    @Test
    fun `рефлексия открыта и показывает склад`() {
        val services = CompletableFuture<List<String>>()
        val requests = ServerReflectionGrpc.newStub(channel()).serverReflectionInfo(object : StreamObserver<ServerReflectionResponse> {
            override fun onNext(value: ServerReflectionResponse) {
                services.complete(value.listServicesResponse.serviceList.map { it.name })
            }
            override fun onError(t: Throwable) { services.completeExceptionally(t) }
            override fun onCompleted() = Unit
        })
        requests.onNext(ServerReflectionRequest.newBuilder().setListServices("*").build())
        assertThat(services.get(5, TimeUnit.SECONDS)).contains(
            WarehouseGrpc.SERVICE_NAME, "grpc.reflection.v1.ServerReflection", "grpc.reflection.v1alpha.ServerReflection",
        )
    }

    @Test
    fun `резерв уменьшает остаток и в REST`() {
        val request = reserve("EL-1003", 5)
        val created = warehouse().reserve(request)
        assertThat(created.status).isEqualTo(ReservationStatus.RESERVATION_STATUS_ACTIVE)
        assertThat(warehouse().reserve(request)).describedAs("повтор").isEqualTo(created)
        val stock = warehouse().getStock(stockOf("EL-1003"))
        assertThat(stock.available to stock.reserved).isEqualTo(55 to 5)
        assertThat(api.get("/api/v1/products/3").body["stock"].intValue()).isEqualTo(55)
        assertThat(statusOf { warehouse().reserve(request.toBuilder().setQuantity(6).build()) }).isEqualTo(Status.Code.ALREADY_EXISTS)
    }

    @Test
    fun `склад различает виды ошибок`() {
        assertThat(statusOf { warehouse().getStock(stockOf("")) }).isEqualTo(Status.Code.INVALID_ARGUMENT)
        assertThat(statusOf { warehouse().getStock(stockOf("NOPE")) }).isEqualTo(Status.Code.NOT_FOUND)
        assertThat(statusOf { warehouse().reserve(reserve("NOPE", 1)) }).isEqualTo(Status.Code.NOT_FOUND)
        assertThat(statusOf { warehouse().reserve(reserve("EL-1003", 0)) }).isEqualTo(Status.Code.INVALID_ARGUMENT)
        assertThat(statusOf { warehouse().reserve(reserve("EL-1003", 101)) }).isEqualTo(Status.Code.INVALID_ARGUMENT)
        assertThat(statusOf { warehouse().reserve(reserve("EL-1003", 1, ttl = 3601)) }).isEqualTo(Status.Code.INVALID_ARGUMENT)
        assertThat(statusOf { warehouse().release(release("nope")) }).isEqualTo(Status.Code.NOT_FOUND)
        val refused = reserve("LTD-9001", 2)
        assertThat(statusOf { warehouse().reserve(refused) }).isEqualTo(Status.Code.FAILED_PRECONDITION)
        assertThat(statusOf { warehouse().release(release(refused.reservationId)) }).describedAs("отказ не создаёт резерв")
            .isEqualTo(Status.Code.NOT_FOUND)
    }

    @Test
    fun `истёкший резерв нельзя снять ещё раз`() {
        val id = warehouse().reserve(reserve("EL-1003", 5, ttl = 1)).reservationId
        await().atMost(WAIT).untilAsserted { assertThat(available("EL-1003")).isEqualTo(60) }
        assertThat(warehouse().release(release(id)).status).isEqualTo(ReservationStatus.RESERVATION_STATUS_EXPIRED)
        assertThat(available("EL-1003")).isEqualTo(60)

        lab.setActiveFaults(setOf(ProtocolFaults.DOUBLE_RELEASE))
        warehouse().release(release(id))
        assertThat(available("EL-1003")).isEqualTo(65)
        assertThat(lab.drainEvidence()).containsExactly(EvidenceType.STOCK_FROM_NOWHERE)
    }

    @Test
    fun `поток видит заказы из REST и закрывается при сбросе`() {
        val watch = Watch().also { warehouseAsync().watchStock(watch("EL-1003"), it) }
        watch.awaitValues(60)
        val me = api.newCustomer()
        me.addToCart(3, 2).ok()
        me.placeOrder().ok(201)
        watch.awaitValues(60, 58)
        stand.reset()
        await().atMost(WAIT).untilAsserted { assertThat(watch.failure).isEqualTo(Status.Code.UNAVAILABLE) }
        assertThat(statusOf { warehouse().watchStock(watch("NOPE")).next() }).isEqualTo(Status.Code.NOT_FOUND)
    }

    @Test
    fun `код замка виден покупателю, но не сотруднику`() {
        lab.setFlags(mapOf(FlagName.OPEN_STREAM to "QA{test}"))
        lab.setActiveFaults(setOf(ProtocolFaults.WATCH_OPEN_ACCESS))
        assertThat(warehouse().watchStock(watch("EL-1003")).next().location).isEqualTo("Стеллаж 3")
        assertThat(warehouse(BUYER).watchStock(watch("EL-1003")).next().location).contains("QA{test}")
        assertThat(statusOf { warehouse(null).watchStock(watch("EL-1003")).next() }).isEqualTo(Status.Code.UNAUTHENTICATED)
    }

    // --- помощники ---------------------------------------------------------------

    private fun buyer() = api.loggedIn(BUYER)
    private fun staff() = api.loggedIn(SUPPORT)

    private class GraphResult(val text: String, body: JsonNode) {
        /** Нет, если запрос отклонён целиком. */
        val data: JsonNode by lazy { body["data"] }
        val errors: List<JsonNode> = body["errors"]?.values()?.toList().orEmpty()
        val code: String? = errors.firstOrNull()?.get("extensions")?.get("code")?.stringValue()
        val dbQueries: Int by lazy { body["extensions"]["dbQueries"].intValue() }
    }

    private fun Api.graph(query: String): GraphResult = post("/graphql", mapOf("query" to query)).ok(200).let { GraphResult(it.text, it.body) }

    private fun allPages(sort: String, first: Int): List<String> = buildList {
        var after = ""
        do {
            val page = api.graph("{ products(sort: $sort, first: $first $after) { nodes { sku } pageInfo { hasNextPage endCursor } } }").data["products"]
            page["nodes"].values().forEach { add(it["sku"].stringValue()) }
            after = """, after: "${page["pageInfo"]["endCursor"].stringValue()}""""
        } while (page["pageInfo"]["hasNextPage"].booleanValue())
    }

    /** Каждый круг добавляет два уровня. */
    private fun deepQuery(rounds: Int): String =
        "{ product(id: 14) { " + "reviews { product { ".repeat(rounds) + "sku" + " } }".repeat(rounds) + " } }"

    private class SoapResult(val fields: Map<String, String>, val code: String?) {
        fun ok(): Map<String, String> {
            check(code == null) { "Ожидали ответ, получили ошибку $code" }
            return fields
        }
    }

    private fun Api.invoice(orderId: Long) = soap("<b:GetInvoiceRequest><b:orderId>$orderId</b:orderId></b:GetInvoiceRequest>")

    private fun Api.refund(orderId: Long, amount: String, requestId: String = UUID.randomUUID().toString()) = soap(
        "<b:RefundRequest><b:requestId>$requestId</b:requestId><b:orderId>$orderId</b:orderId><b:amount>$amount</b:amount></b:RefundRequest>"
    )

    /** Успешный ответ заодно проверяется по XSD. */
    private fun Api.soap(payload: String): SoapResult {
        val envelope = """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" xmlns:b="http://qa.polygon/billing/v1"><s:Body>$payload</s:Body></s:Envelope>"""
        val response = send("POST", "/ws", envelope, contentType = "text/xml; charset=utf-8")
        val document = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(response.text.byteInputStream())
        val content = document.getElementsByTagNameNS("*", "Body").item(0).children().single()
        if (content.localName == "Fault") {
            assertThat(response.status).isEqualTo(500)
            return SoapResult(emptyMap(), document.getElementsByTagNameNS("http://qa.polygon/billing/v1", "code").item(0).textContent)
        }
        SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI).newSchema(ClassPathResource("soap/billing.xsd").url)
            .newValidator().validate(DOMSource(content))
        return SoapResult(content.children().associate { it.localName to it.textContent }, null)
    }

    private fun Node.children(): List<Element> = (0 until childNodes.length).map(childNodes::item).filterIsInstance<Element>()

    private fun channel(): ManagedChannel =
        ManagedChannelBuilder.forAddress("localhost", grpc.port).usePlaintext().build().also { channels += it }

    private fun authorization(email: String?) = Metadata().apply {
        if (email != null) {
            val token = api.login(email).ok().body["accessToken"].stringValue()
            put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer $token")
        }
    }.let(MetadataUtils::newAttachHeadersInterceptor)

    private fun warehouse(email: String? = SUPPORT) = WarehouseGrpc.newBlockingStub(channel()).withInterceptors(authorization(email))
    private fun warehouseAsync() = WarehouseGrpc.newStub(channel()).withInterceptors(authorization(SUPPORT))
    private fun available(sku: String) = warehouse().getStock(stockOf(sku)).available

    private fun statusOf(call: () -> Any): Status.Code = try {
        call()
        Status.Code.OK
    } catch (e: StatusRuntimeException) {
        e.status.code
    }

    private fun stockOf(sku: String) = GetStockRequest.newBuilder().setSku(sku).build()
    private fun watch(sku: String) = WatchStockRequest.newBuilder().setSku(sku).build()
    private fun release(id: String) = ReleaseRequest.newBuilder().setReservationId(id).build()
    private fun reserve(sku: String, quantity: Int, ttl: Int = 0): ReserveRequest = ReserveRequest.newBuilder()
        .setReservationId(UUID.randomUUID().toString()).setSku(sku).setQuantity(quantity).setTtlSeconds(ttl).build()

    private class Watch : StreamObserver<Stock> {
        val values = CopyOnWriteArrayList<Int>()

        @Volatile
        var failure: Status.Code? = null

        override fun onNext(value: Stock) { values += value.available }
        override fun onError(t: Throwable) { failure = Status.fromThrowable(t).code }
        override fun onCompleted() = Unit

        fun awaitValues(vararg expected: Int) =
            await().atMost(WAIT).untilAsserted { assertThat(values).containsExactly(*expected.toTypedArray()) }
    }

    private companion object {
        const val BUYER = "buyer@qa.local"
        const val SUPPORT = "support@qa.local"
        const val ADMIN = "admin@qa.local"
        val WAIT: Duration = Duration.ofSeconds(4)
    }
}
