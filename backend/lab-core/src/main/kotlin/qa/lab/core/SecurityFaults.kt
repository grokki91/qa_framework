package qa.lab.core

/** Дефекты лаборатории безопасности. Описания — там же, где у [ShopFaults]. */
object SecurityFaults {
    const val JWT_UNSIGNED = "security.jwt-unsigned"
    const val JWT_WEAK_KEY = "security.jwt-weak-key"
    const val LOGIN_BRUTEFORCE = "security.login-bruteforce"
    const val PASSWORD_KEEPS_SESSIONS = "security.password-keeps-sessions"

    const val SQL_INJECTION = "security.sql-injection"
    const val XXE = "security.xxe"
    const val STORED_XSS = "security.stored-xss"
    const val UPLOAD_TYPE_TRUSTED = "security.upload-type-trusted"

    const val PATH_TRAVERSAL = "security.path-traversal"
    const val PREDICTABLE_LINK = "security.predictable-link"
    const val ADMIN_LIST_OPEN = "security.admin-list-open"
    const val AUTHOR_EXPOSED = "security.author-exposed"

    const val SSRF = "security.ssrf"
    const val CORS_ANY_ORIGIN = "security.cors-any-origin"

    val ALL: Set<String> = linkedSetOf(
        JWT_UNSIGNED, JWT_WEAK_KEY, LOGIN_BRUTEFORCE, PASSWORD_KEEPS_SESSIONS,
        SQL_INJECTION, XXE, STORED_XSS, UPLOAD_TYPE_TRUSTED,
        PATH_TRAVERSAL, PREDICTABLE_LINK, ADMIN_LIST_OPEN, AUTHOR_EXPOSED,
        SSRF, CORS_ANY_ORIGIN,
    )
}
