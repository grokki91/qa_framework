package qa.polygon.support

import io.restassured.RestAssured.given
import io.restassured.builder.RequestSpecBuilder
import io.restassured.common.config.NumberReturnType.BIG_DECIMAL
import io.restassured.config.JsonConfig
import io.restassured.config.RestAssuredConfig
import io.restassured.http.ContentType
import io.restassured.response.Response
import io.restassured.specification.RequestSpecification
import java.util.UUID

/** Готовые пользователи стенда. Пароль у всех одинаковый. */
object Accounts {
    const val BUYER = "buyer@qa.local"
    const val ANNA = "anna@qa.local"
    const val SUPPORT = "support@qa.local"
    const val ADMIN = "admin@qa.local"
    const val PASSWORD = "Password1"
}

/** Вход в API магазина. Адрес можно поменять переменной окружения SHOP_URL. */
object Shop {

    private val baseUrl = System.getenv("SHOP_URL") ?: "http://localhost:8080"

    private val specification: RequestSpecification = RequestSpecBuilder()
        .setBaseUri(baseUrl)
        .setBasePath("/api/v1")
        .setContentType(ContentType.JSON)
        // Деньги читаем как BigDecimal: у float и double копейки теряются
        .setConfig(RestAssuredConfig.config().jsonConfig(JsonConfig.jsonConfig().numberReturnType(BIG_DECIMAL)))
        .build()

    /** Запрос без авторизации. */
    fun anonymous(): RequestSpecification = given().spec(specification)

    /** Запрос от имени пользователя. */
    fun authorized(accessToken: String): RequestSpecification =
        anonymous().header("Authorization", "Bearer $accessToken")

    /** Запрос GraphQL. Без токена доступна только витрина. */
    fun graphql(query: String, accessToken: String? = null): Response {
        val request = if (accessToken == null) anonymous() else authorized(accessToken)
        return request.basePath("/graphql").body(mapOf("query" to query)).post()
    }

    fun login(email: String, password: String = Accounts.PASSWORD): Response =
        anonymous().body(mapOf("email" to email, "password" to password)).post("/auth/login")

    fun tokenOf(email: String): String =
        login(email).then().statusCode(200).extract().path("accessToken")

    /** Новый покупатель с пустой корзиной. Так тесты не мешают друг другу. */
    fun newCustomerToken(): String {
        val email = "user-${UUID.randomUUID()}@qa.local"
        anonymous().body(mapOf("email" to email, "password" to Accounts.PASSWORD, "name" to "Автотест"))
            .post("/auth/register").then().statusCode(201)
        return tokenOf(email)
    }
}
