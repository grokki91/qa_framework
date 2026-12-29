package qa.flaky

import io.restassured.RestAssured.given
import io.restassured.builder.RequestSpecBuilder
import io.restassured.common.config.NumberReturnType.BIG_DECIMAL
import io.restassured.config.JsonConfig
import io.restassured.config.RestAssuredConfig
import io.restassured.http.ContentType
import io.restassured.specification.RequestSpecification
import java.util.UUID

/** Покупатель, которого создали специально для теста. */
class Customer(val email: String, val token: String)

/** Вход в API магазина и доставки. Здесь ошибок нет, чинить нужно тесты. */
object Shop {

    private val shopUrl = System.getenv("SHOP_URL") ?: "http://localhost:8080"
    private val deliveryUrl = System.getenv("DELIVERY_URL") ?: "http://localhost:8082"

    /** Запрос к магазину без авторизации. */
    fun anonymous(): RequestSpecification = request(shopUrl)

    /** Запрос к магазину от имени пользователя. */
    fun authorized(token: String): RequestSpecification = anonymous().header("Authorization", "Bearer $token")

    /** Запрос к сервису доставки. Авторизация там не нужна. */
    fun delivery(): RequestSpecification = request(deliveryUrl)

    fun tokenOf(email: String): String =
        anonymous().body(mapOf("email" to email, "password" to PASSWORD)).post("/auth/login")
            .then().statusCode(200).extract().path("accessToken")

    fun newCustomer(): Customer {
        val email = "user-${UUID.randomUUID()}@qa.local"
        anonymous().body(mapOf("email" to email, "password" to PASSWORD, "name" to "Автотест"))
            .post("/auth/register").then().statusCode(201)
        return Customer(email, tokenOf(email))
    }

    fun addToCart(token: String, productId: Int) {
        authorized(token).body(mapOf("productId" to productId, "quantity" to 1)).post("/cart/items").then().statusCode(200)
    }

    private fun request(url: String): RequestSpecification = given().spec(
        RequestSpecBuilder().setBaseUri(url).setBasePath("/api/v1").setContentType(ContentType.JSON)
            // Деньги читаем как BigDecimal: у float и double копейки теряются
            .setConfig(RestAssuredConfig.config().jsonConfig(JsonConfig.jsonConfig().numberReturnType(BIG_DECIMAL)))
            .build()
    )

    private const val PASSWORD = "Password1"
}
