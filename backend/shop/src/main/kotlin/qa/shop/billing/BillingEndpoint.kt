package qa.shop.billing

import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered
import org.springframework.core.io.ClassPathResource
import org.springframework.http.HttpStatus
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.ws.config.annotation.WsConfigurer
import org.springframework.ws.context.MessageContext
import org.springframework.ws.server.EndpointInterceptor
import org.springframework.ws.server.endpoint.AbstractEndpointExceptionResolver
import org.springframework.ws.server.endpoint.annotation.Endpoint
import org.springframework.ws.server.endpoint.annotation.PayloadRoot
import org.springframework.ws.server.endpoint.annotation.RequestPayload
import org.springframework.ws.server.endpoint.annotation.ResponsePayload
import org.springframework.ws.soap.SoapMessage
import org.springframework.ws.soap.server.endpoint.interceptor.PayloadValidatingInterceptor
import org.springframework.ws.wsdl.wsdl11.DefaultWsdl11Definition
import org.springframework.xml.xsd.SimpleXsdSchema
import org.xml.sax.SAXParseException
import qa.lab.core.LabBus
import qa.lab.core.ProtocolFaults
import qa.shop.common.ApiException
import qa.shop.common.badRequest
import qa.shop.common.unauthorized
import qa.shop.users.User
import java.util.Locale
import javax.xml.namespace.QName
import javax.xml.transform.TransformerFactory
import javax.xml.transform.stream.StreamSource

@Endpoint
class BillingEndpoint(private val billing: BillingService) {

    @PayloadRoot(namespace = Billing.NAMESPACE, localPart = "GetInvoiceRequest")
    @ResponsePayload
    fun invoice(@RequestPayload request: GetInvoiceRequest): GetInvoiceResponse = billing.invoice(request.orderId)

    @PayloadRoot(namespace = Billing.NAMESPACE, localPart = "RefundRequest")
    @ResponsePayload
    fun refund(@RequestPayload request: RefundRequest): RefundResponse = billing.refund(request)
}

@Configuration
class BillingConfig(private val lab: LabBus) : WsConfigurer {

    /** Имя бина — это имя файла: `/ws/billing.wsdl`. */
    @Bean
    fun billing(billingSchema: SimpleXsdSchema) = DefaultWsdl11Definition().apply {
        setSchema(billingSchema)
        setPortTypeName("Billing")
        setLocationUri("/ws")
        setTargetNamespace(Billing.NAMESPACE)
    }

    @Bean
    fun billingSchema() = SimpleXsdSchema(ClassPathResource("soap/billing.xsd"))

    override fun addInterceptors(interceptors: MutableList<EndpointInterceptor>) {
        interceptors += StaffOnly()
        interceptors += SchemaCheck(lab).apply {
            setSchema(ClassPathResource("soap/billing.xsd"))
            afterPropertiesSet()
        }
    }
}

/** Права проверяются раньше схемы: чужому незачем знать, что не так с его запросом. */
private class StaffOnly : EndpointInterceptor {

    override fun handleRequest(messageContext: MessageContext, endpoint: Any): Boolean {
        val user = SecurityContextHolder.getContext().authentication?.principal as? User
            ?: throw unauthorized("UNAUTHORIZED", "Нужен действующий access-токен")
        if (!user.isStaff) throw ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Недостаточно прав")
        return true
    }

    override fun handleResponse(messageContext: MessageContext, endpoint: Any) = true
    override fun handleFault(messageContext: MessageContext, endpoint: Any) = true
    override fun afterCompletion(messageContext: MessageContext, endpoint: Any, ex: Exception?) = Unit
}

private class SchemaCheck(private val lab: LabBus) : PayloadValidatingInterceptor() {

    override fun handleRequestValidationErrors(messageContext: MessageContext, errors: Array<SAXParseException>): Boolean {
        // Дефект: нарушение схемы замечено, но запрос всё равно выполняется
        if (lab.isFaultOn(ProtocolFaults.SCHEMA_NOT_CHECKED)) return true
        throw badRequest("SCHEMA_VIOLATION", "Запрос не соответствует XSD: ${errors.joinToString("; ") { it.message.orEmpty() }}")
    }
}

/** Превращает ошибки в SOAP Fault. Код лежит в `detail`, подробности внутренних сбоев наружу не выходят. */
@Component
class BillingFaults : AbstractEndpointExceptionResolver() {

    private val log = LoggerFactory.getLogger(javaClass)

    init {
        order = Ordered.HIGHEST_PRECEDENCE
    }

    override fun resolveExceptionInternal(messageContext: MessageContext, endpoint: Any?, ex: Exception): Boolean {
        val body = (messageContext.response as SoapMessage).soapBody
        val expected = ex as? ApiException
        val fault = if (expected != null) {
            body.addClientOrSenderFault(expected.message, Locale.of("ru"))
        } else {
            log.error("Unexpected error", ex)
            body.addServerOrReceiverFault("Внутренняя ошибка сервера", Locale.of("ru"))
        }
        val result = fault.addFaultDetail().addFaultDetailElement(QName(Billing.NAMESPACE, "ErrorDetail", "b")).result
        val code = expected?.code ?: "INTERNAL_ERROR"
        TransformerFactory.newInstance().newTransformer().transform(
            StreamSource("<code xmlns=\"${Billing.NAMESPACE}\">$code</code>".reader()), result,
        )
        return true
    }
}
