package qa.shop

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import qa.lab.core.DatabaseFaults
import qa.lab.core.EvidenceType
import qa.lab.core.FlagName
import qa.lab.core.StandConditions
import qa.lab.core.one
import java.math.BigDecimal
import java.time.OffsetDateTime

/** Осторожно, спойлеры: эталонные проверки переноса данных, отчётов и транзакций. */
class DatabaseTest : ShopTestBase() {

    @Autowired lateinit var jdbc: JdbcClient

    private val probes: Map<String, () -> Unit> = mapOf(
        DatabaseFaults.ROWS_LOST to {
            migrate()
            assertThat(number("SELECT count(*) FROM legacy_orders l WHERE NOT EXISTS (SELECT 1 FROM archive_orders a WHERE a.legacy_number = l.number)")).isZero()
        },
        DatabaseFaults.AMOUNT_TRUNCATED to {
            migrate()
            assertThat(
                number(
                    """
                    SELECT count(*) FROM archive_orders a JOIN legacy_orders l ON l.number = a.legacy_number
                     WHERE a.amount <> replace(replace(l.amount, ' ', ''), ',', '.')::numeric
                    """
                )
            ).isZero()
        },
        DatabaseFaults.TIME_SHIFTED to {
            migrate()
            val first = admin().get("/api/v1/admin/archive?email=client1@old.qa.local").ok().body[0]
            assertThat(first["legacyNumber"].stringValue()).isEqualTo("A-00001")
            assertThat(OffsetDateTime.parse(first["orderedAt"].stringValue())).isEqualTo(OffsetDateTime.parse("2023-01-01T07:13:00+03:00"))
        },
        DatabaseFaults.RERUN_DUPLICATES to {
            repeat(2) { migrate() }
            assertThat(number("SELECT count(*) - count(DISTINCT legacy_number) FROM archive_orders")).isZero()
        },
        DatabaseFaults.INDEX_MISSING to {
            migrate()
            val plan = jdbc.sql("EXPLAIN SELECT * FROM archive_orders WHERE customer_email = 'client1@old.qa.local'").query(String::class.java).list()
            assertThat(plan.joinToString("\n")).doesNotContain("Seq Scan")
        },
        DatabaseFaults.REPORT_FANOUT to {
            sellTwoProducts(coupon = null)
            assertThat(admin().get("/api/v1/admin/reports/sales").ok().body["revenue"].decimalValue()).isEqualByComparingTo(revenue())
        },
        DatabaseFaults.REPORT_NULL_COUPON to {
            sellTwoProducts(coupon = "WELCOME10")
            val rows = admin().get("/api/v1/admin/reports/coupons").ok().body.values()
            assertThat(rows.sumOf { it["revenue"].decimalValue() }).isEqualByComparingTo(revenue())
        },
        DatabaseFaults.PARTIAL_UPDATE to {
            assertThat(changePrices(3L to "1.00", 999L to "1.00").code).isEqualTo("PRODUCT_NOT_FOUND")
            assertThat(price(3)).isEqualByComparingTo("1990.00")
        },
    )

    @Test
    fun `у каждого дефекта есть эталонная проверка`() {
        assertThat(probes.keys).isEqualTo(DatabaseFaults.ALL)
    }

    @TestFactory
    fun `исправная версия проходит все проверки`() = probes.map { (fault, probe) ->
        DynamicTest.dynamicTest(fault) {
            cleanWorld()
            probe()
        }
    }

    @TestFactory
    fun `каждый дефект ловится своей проверкой и только ею`() = probes.keys.map { active ->
        DynamicTest.dynamicTest(active) {
            for ((name, probe) in probes) {
                cleanWorld()
                lab.setActiveFaults(setOf(active))
                if (name == active) assertThatThrownBy { probe() }.isInstanceOf(AssertionError::class.java)
                else try {
                    probe()
                } catch (e: Throwable) {
                    throw AssertionError("Дефект $active сломал чужую проверку $name", e)
                }
            }
        }
    }

    @Test
    fun `архив, отчёты и цены открыты только администратору`() {
        val support = api.loggedIn("support@qa.local")
        assertThat(support.post("/api/v1/admin/archive/migration").status).isEqualTo(403)
        assertThat(support.get("/api/v1/admin/reports/sales").status).isEqualTo(403)
        assertThat(support.get("/api/v1/admin/reports/coupons").status).isEqualTo(403)
        assertThat(support.post("/api/v1/admin/prices", mapOf("prices" to emptyList<Any>())).status).isEqualTo(403)
        assertThat(api.get("/api/v1/admin/archive?email=x").status).isEqualTo(401)
        assertThat(admin().post("/api/v1/admin/prices", mapOf("prices" to emptyList<Any>())).code).isEqualTo("VALIDATION_ERROR")
    }

    @Test
    fun `прайс-лист меняет все цены и версии товаров`() {
        changePrices(5L to "10.50", 3L to "1.00").ok(204)
        assertThat(price(3)).isEqualByComparingTo("1.00")
        assertThat(price(5)).isEqualByComparingTo("10.50")
        assertThat(api.get("/api/v1/products/3").header("ETag")).isEqualTo("\"v2\"")
    }

    @Test
    fun `потерянный заказ с секретом один, а похожих кодов много`() {
        lab.setFlags(mapOf(FlagName.LOST_ORDER to "QA{lost-order-1}"))
        seeder.reset()
        lab.setActiveFaults(setOf(DatabaseFaults.ROWS_LOST))
        migrate()
        val lost = jdbc.sql("SELECT note FROM legacy_orders WHERE note IS NOT NULL AND number NOT IN (SELECT legacy_number FROM archive_orders)")
            .query(String::class.java).list()
        assertThat(lost).containsExactly("Код выдачи: QA{lost-order-1}")
        assertThat(number("SELECT count(*) FROM legacy_orders WHERE note LIKE '%QA{%'")).isGreaterThan(100)
    }

    @Test
    fun `дефекты оставляют следы`() {
        lab.setActiveFaults(setOf(DatabaseFaults.RERUN_DUPLICATES, DatabaseFaults.PARTIAL_UPDATE))
        migrate()
        changePrices(999L to "1.00")
        assertThat(lab.drainEvidence()).isEmpty()
        migrate()
        changePrices(3L to "1.00", 999L to "1.00")
        assertThat(lab.drainEvidence()).containsExactly(EvidenceType.ARCHIVE_DUPLICATED, EvidenceType.PARTIAL_UPDATE)
    }

    @Test
    fun `после соседа на стенде другие данные`() {
        lab.setConditions(setOf(StandConditions.BUSY))
        try {
            seeder.reset()
        } finally {
            lab.setConditions(emptySet())
        }
        assertThat(api.get("/api/v1/products").ok().body["totalElements"].intValue()).isEqualTo(27)
        assertThat(api.get("/api/v1/products/24").ok().body["stock"].intValue()).isZero()
    }

    private fun admin() = api.loggedIn("admin@qa.local")

    private fun migrate() = admin().post("/api/v1/admin/archive/migration").ok(200)

    private fun changePrices(vararg prices: Pair<Long, String>) =
        admin().post("/api/v1/admin/prices", mapOf("prices" to prices.map { (id, price) -> mapOf("productId" to id, "price" to price.toBigDecimal()) }))

    private fun price(id: Long): BigDecimal = api.get("/api/v1/products/$id").ok().body["price"].decimalValue()

    private fun revenue(): BigDecimal = admin().get("/api/v1/admin/summary").ok().body["revenue"].decimalValue()

    private fun number(sql: String): Long = jdbc.sql(sql).one<Long>()

    private fun sellTwoProducts(coupon: String?) {
        val me = api.newCustomer()
        me.addToCart(3).ok()
        me.addToCart(14, 2).ok()
        coupon?.let { me.put("/api/v1/cart/coupon", mapOf("code" to it)).ok() }
        val id = me.placeOrder().ok(201).body["id"].longValue()
        me.post("/api/v1/orders/$id/payment", mapOf("cardNumber" to "4242424242424242")).ok()
    }
}
