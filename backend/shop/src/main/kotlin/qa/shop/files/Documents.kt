package qa.shop.files

import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import qa.lab.core.LabBus
import qa.lab.core.SecurityFaults
import qa.shop.common.notFound

@RestController
@RequestMapping("/api/v1/documents")
@Tag(name = "Документы")
class DocumentController(private val files: SiteFiles, private val lab: LabBus) {

    @GetMapping(produces = [MediaType.TEXT_PLAIN_VALUE + ";charset=UTF-8"])
    fun read(@Parameter(description = "oferta.txt, delivery.txt или returns.txt") @RequestParam name: String): String {
        val path = "${SiteFiles.DOCUMENTS}/$name"
        // Дефект: имя подставляется в путь как есть, вместе с «../». Папка показывает своё содержимое
        val content =
            if (lab.isFaultOn(SecurityFaults.PATH_TRAVERSAL)) files.read(path) ?: files.list(path)?.joinToString("\n")
            else files.read(path).takeIf { name in PUBLIC }
        return content ?: throw notFound("DOCUMENT_NOT_FOUND", "Документ не найден")
    }

    private companion object {
        val PUBLIC = setOf("oferta.txt", "delivery.txt", "returns.txt")
    }
}
