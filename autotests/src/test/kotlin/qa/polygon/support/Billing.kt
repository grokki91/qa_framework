package qa.polygon.support

import io.restassured.RestAssured.given
import io.restassured.response.Response

/** Запросы к бухгалтерии по SOAP. Ответ разбирайте через `path("Envelope.Body...")`. */
object Billing {

    private val baseUrl = System.getenv("SHOP_URL") ?: "http://localhost:8080"

    fun invoice(accessToken: String, orderId: Long): Response =
        send(accessToken, "<b:GetInvoiceRequest><b:orderId>$orderId</b:orderId></b:GetInvoiceRequest>")

    fun refund(accessToken: String, requestId: String, orderId: Long, amount: String): Response = send(
        accessToken,
        "<b:RefundRequest><b:requestId>$requestId</b:requestId><b:orderId>$orderId</b:orderId><b:amount>$amount</b:amount></b:RefundRequest>",
    )

    private fun send(accessToken: String, payload: String): Response =
        given()
            .header("Authorization", "Bearer $accessToken")
            .contentType("text/xml; charset=utf-8")
            .body(
                """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" xmlns:b="http://qa.polygon/billing/v1">""" +
                    "<s:Body>$payload</s:Body></s:Envelope>"
            )
            .post("$baseUrl/ws")
}
