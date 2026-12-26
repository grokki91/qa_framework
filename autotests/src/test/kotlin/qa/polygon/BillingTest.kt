package qa.polygon

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import qa.polygon.support.Accounts
import qa.polygon.support.Billing
import qa.polygon.support.Shop

@DisplayName("SOAP: бухгалтерия")
class BillingTest {

    @Test
    @DisplayName("SOAP-2: неизвестный заказ — это Fault с кодом")
    fun unknownOrderIsFault() {
        val response = Billing.invoice(Shop.tokenOf(Accounts.SUPPORT), orderId = 999_999)

        assertThat(response.statusCode).isEqualTo(500)
        assertThat(response.xmlPath().getString("Envelope.Body.Fault.detail.ErrorDetail.code")).isEqualTo("ORDER_NOT_FOUND")
    }

    // Что ещё проверить: доступ (SOAP-1), схему (SOAP-3), НДС (SOAP-4), сумму возвратов (SOAP-5), повторы (SOAP-6).
    // Для возвратов есть готовый Billing.refund
}
