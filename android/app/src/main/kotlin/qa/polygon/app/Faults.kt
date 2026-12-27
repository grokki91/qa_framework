package qa.polygon.app

import java.security.MessageDigest

/** Дефекты приложения. Их включает тренажёр, а приложение узнаёт о них от магазина. */
enum class Fault(val id: String) {
    LAST_PAGE_LOST("app.last-page-lost"),
    OFFLINE_BLANK("app.offline-blank"),
    RETRY_DEAD("app.retry-dead"),
    LINK_IGNORED("app.link-ignored"),
    INPUT_LOST("app.input-lost"),
    DOUBLE_TAP("app.double-tap"),
    KOPECKS_HIDDEN("app.kopecks-hidden"),
    PREVIOUS_USER("app.previous-user");

    /** По сети идёт не название, а отпечаток: иначе ответ магазина был бы подсказкой. */
    val fingerprint: String = MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
        .take(4).joinToString("") { "%02x".format(it) }
}
