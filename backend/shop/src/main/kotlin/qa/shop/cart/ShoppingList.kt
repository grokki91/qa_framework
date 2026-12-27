package qa.shop.cart

import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.ExampleObject
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.MediaType
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.stereotype.Component
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import qa.lab.core.LabBus
import qa.lab.core.SecurityFaults
import qa.shop.common.badRequest
import qa.shop.config.Secured
import qa.shop.files.SiteFiles
import qa.shop.users.User
import java.io.IOException
import java.io.StringReader
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory

data class ShoppingList(val title: String, val items: List<Pair<String, Int>>)

data class ImportResponse(val title: String, val cart: CartResponse)

@Component
class ShoppingListReader(private val files: SiteFiles, private val lab: LabBus) {

    fun read(xml: ByteArray): ShoppingList {
        val factory = DocumentBuilderFactory.newInstance()
        // Дефект: документ может объявить сущность, которая читает файл с сервера
        if (!lab.isFaultOn(SecurityFaults.XXE)) factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        val builder = factory.newDocumentBuilder()
        // Отвечает на все внешние ссылки сам, поэтому настоящие файлы и сеть недоступны даже с дефектом
        builder.setEntityResolver { _, systemId -> InputSource(StringReader(siteFile(systemId))) }
        builder.setErrorHandler(DefaultHandler())

        val root = try {
            builder.parse(xml.inputStream()).documentElement
        } catch (_: SAXException) {
            throw malformed()
        } catch (_: IOException) {
            throw malformed()
        }
        if (root.tagName != "list") throw malformed()
        val items = root.children("item").map {
            it.getAttribute("sku") to (it.getAttribute("quantity").toIntOrNull() ?: throw badRequest("INVALID_QUANTITY", "Количество — целое число"))
        }
        if (items.isEmpty() || items.size > MAX_ITEMS) throw badRequest("VALIDATION_ERROR", "В списке должно быть от 1 до $MAX_ITEMS товаров")
        val title = root.children("title").firstOrNull()?.textContent.orEmpty()
        return ShoppingList(title.trim().take(MAX_TITLE), items)
    }

    private fun siteFile(systemId: String): String {
        val path = runCatching { URI(systemId) }.getOrNull()?.takeIf { it.scheme == "file" }?.path
        return path?.let { files.read(it) ?: files.list(it)?.joinToString("\n") } ?: throw SAXException("Нет доступа к $systemId")
    }

    private fun Element.children(name: String): List<Element> =
        (0 until childNodes.length).map(childNodes::item).filterIsInstance<Element>().filter { it.tagName == name }

    private fun malformed() = badRequest("MALFORMED_REQUEST", "Список не читается: проверьте XML")

    private companion object {
        const val MAX_ITEMS = 50
        const val MAX_TITLE = 200
    }
}

@RestController
@Tag(name = "Корзина")
@Secured
class ShoppingListController(private val reader: ShoppingListReader, private val carts: CartService) {

    @PostMapping("/api/v1/cart/import", consumes = [MediaType.APPLICATION_XML_VALUE])
    @io.swagger.v3.oas.annotations.parameters.RequestBody(
        content = [Content(schema = Schema(type = "string"), examples = [ExampleObject("<list><title>На дачу</title><item sku=\"EL-1003\" quantity=\"1\"/></list>")])]
    )
    fun import(@AuthenticationPrincipal user: User, @RequestBody xml: ByteArray): ImportResponse {
        val list = reader.read(xml)
        return ImportResponse(list.title, carts.addAll(user.id, list.items))
    }
}
