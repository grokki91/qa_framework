package qa.shop.billing

import jakarta.xml.bind.annotation.XmlAccessType
import jakarta.xml.bind.annotation.XmlAccessorType
import jakarta.xml.bind.annotation.XmlRootElement
import jakarta.xml.bind.annotation.XmlType
import java.math.BigDecimal

object Billing {
    const val NAMESPACE = "http://qa.polygon/billing/v1"
}

// Классы повторяют soap/billing.xsd. Поля изменяемые и со значениями по умолчанию: так их заполняет JAXB.

@XmlRootElement(name = "GetInvoiceRequest")
@XmlAccessorType(XmlAccessType.FIELD)
class GetInvoiceRequest {
    var orderId: Long = 0
}

@XmlRootElement(name = "GetInvoiceResponse")
@XmlAccessorType(XmlAccessType.FIELD)
@XmlType(propOrder = ["number", "orderId", "orderStatus", "line", "discount", "deliveryFee", "total", "vat", "refunded"])
class GetInvoiceResponse(
    var number: String = "",
    var orderId: Long = 0,
    var orderStatus: String = "",
    var line: List<InvoiceLine> = emptyList(),
    var discount: BigDecimal = BigDecimal.ZERO,
    var deliveryFee: BigDecimal = BigDecimal.ZERO,
    var total: BigDecimal = BigDecimal.ZERO,
    var vat: BigDecimal = BigDecimal.ZERO,
    var refunded: BigDecimal = BigDecimal.ZERO,
)

@XmlAccessorType(XmlAccessType.FIELD)
@XmlType(propOrder = ["sku", "name", "unitPrice", "quantity", "amount"])
class InvoiceLine(
    var sku: String = "",
    var name: String = "",
    var unitPrice: BigDecimal = BigDecimal.ZERO,
    var quantity: Int = 0,
    var amount: BigDecimal = BigDecimal.ZERO,
)

@XmlRootElement(name = "RefundRequest")
@XmlAccessorType(XmlAccessType.FIELD)
class RefundRequest {
    var requestId: String = ""
    var orderId: Long = 0
    var amount: BigDecimal = BigDecimal.ZERO
    var reason: String? = null
}

@XmlRootElement(name = "RefundResponse")
@XmlAccessorType(XmlAccessType.FIELD)
@XmlType(propOrder = ["refundId", "orderId", "amount", "refundedTotal", "remaining"])
class RefundResponse(
    var refundId: Long = 0,
    var orderId: Long = 0,
    var amount: BigDecimal = BigDecimal.ZERO,
    var refundedTotal: BigDecimal = BigDecimal.ZERO,
    var remaining: BigDecimal = BigDecimal.ZERO,
)
