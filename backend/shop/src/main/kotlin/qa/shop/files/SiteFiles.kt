package qa.shop.files

import org.springframework.stereotype.Component
import qa.lab.core.FlagName
import qa.lab.core.LabBus

/**
 * Папка сайта. Она существует только в памяти: дефекты с чтением файлов ведут себя как настоящие,
 * но до файлов контейнера или вашего компьютера через них не добраться.
 */
@Component
class SiteFiles(private val lab: LabBus) {

    fun read(path: String): String? = files()[normalize(path)]

    /** Имена файлов и папок внутри папки. null, если такой папки нет. */
    fun list(path: String): List<String>? {
        val prefix = normalize(path).removeSuffix("/") + "/"
        return files().keys.filter { it.startsWith(prefix) }
            .map { it.removePrefix(prefix) }
            .map { if ('/' in it) it.substringBefore('/') + "/" else it }
            .distinct().sorted().ifEmpty { null }
    }

    private fun files(): Map<String, String> = mapOf(
        "$DOCUMENTS/oferta.txt" to "Публичная оферта. Покупая товар, вы соглашаетесь его получить.",
        "$DOCUMENTS/delivery.txt" to "Доставка стоит 299 рублей. От 3000 рублей — бесплатно.",
        "$DOCUMENTS/returns.txt" to "Вернуть товар можно за 14 дней, если вы его не съели.",
        "$ROOT/private/payment.key" to "Ключ платёжного шлюза: ${lab.flag(FlagName.SPARE_FILES) ?: lab.flag(FlagName.SHOPPING_LIST) ?: "sk_test_0000000000"}",
        "$ROOT/private/todo.txt" to "Убрать ключи из папки сайта. Срок: вчера.",
    )

    private fun normalize(path: String): String {
        val parts = ArrayDeque<String>()
        for (part in path.split('/')) when (part) {
            "", "." -> {}
            ".." -> parts.removeLastOrNull()
            else -> parts += part
        }
        return "/" + parts.joinToString("/")
    }

    companion object {
        const val ROOT = "/srv/shop"
        const val DOCUMENTS = "$ROOT/documents"
    }
}
