package qa.shop.common

import java.security.MessageDigest
import java.util.HexFormat

fun sha256(value: String): String =
    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))
