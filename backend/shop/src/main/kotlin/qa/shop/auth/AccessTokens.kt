package qa.shop.auth

import com.nimbusds.jose.jwk.source.ImmutableSecret
import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.jose.jws.MacAlgorithm
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.security.oauth2.jwt.JwtTimestampValidator
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder
import org.springframework.stereotype.Component
import qa.lab.core.LabBus
import qa.lab.core.SecurityFaults
import qa.shop.config.ShopProperties
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Выпускает и проверяет access-токены. Им пользуются все протоколы: REST, GraphQL, SOAP, gRPC и чат. */
@Component
class AccessTokens(properties: ShopProperties, private val lab: LabBus, private val mapper: ObjectMapper) : JwtDecoder {

    private val key = SecretKeySpec(properties.jwt.secret.toByteArray(), HMAC)
    private val encoder = NimbusJwtEncoder(ImmutableSecret(key))
    private val strict = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build()

    fun issue(userId: UUID, ttl: Duration): String {
        val now = Instant.now()
        val claims = JwtClaimsSet.builder()
            .issuer("qa-polygon").subject(userId.toString()).id(UUID.randomUUID().toString())
            .issuedAt(now).expiresAt(now.plus(ttl))
            .build()
        // Дефект: ключ подписи — слово из любого словаря паролей
        if (lab.isFaultOn(SecurityFaults.JWT_WEAK_KEY)) return signWithWeakKey(claims)
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).tokenValue
    }

    override fun decode(token: String): Jwt = try {
        strict.decode(token)
    } catch (e: JwtException) {
        decodeLeniently(token) ?: throw e
    }

    /** Только для дефектов. На исправной версии всегда возвращает null. */
    private fun decodeLeniently(token: String): Jwt? {
        val parts = token.split(".")
        if (parts.size != 3) return null
        val (header, payload, signature) = parts
        val headers = json(header) ?: return null
        val accepted = when {
            // Дефект: токен сам говорит, что подпись ему не нужна, и сервер соглашается
            "none".equals(headers["alg"] as? String, ignoreCase = true) -> signature.isEmpty() && lab.isFaultOn(SecurityFaults.JWT_UNSIGNED)
            headers["alg"] == "HS256" ->
                lab.isFaultOn(SecurityFaults.JWT_WEAK_KEY) &&
                    MessageDigest.isEqual(weakSignature("$header.$payload").toByteArray(), signature.toByteArray())
            else -> false
        }
        if (!accepted) return null

        val jwt = try {
            val claims = checkNotNull(CLAIMS.convert(checkNotNull(json(payload))))
            Jwt.withTokenValue(token).headers { it.putAll(headers) }.claims { it.putAll(claims) }.build()
        } catch (e: RuntimeException) {
            throw BadJwtException("Токен не читается", e)
        }
        if (JwtTimestampValidator().validate(jwt).hasErrors()) throw BadJwtException("Срок действия токена истёк")
        return jwt
    }

    private fun json(part: String): Map<String, Any>? =
        runCatching { mapper.readValue<Map<String, Any>>(Base64.getUrlDecoder().decode(part)) }.getOrNull()

    private fun signWithWeakKey(claims: JwtClaimsSet): String {
        val payload = claims.claims.mapValues { (_, value) -> if (value is Instant) value.epochSecond else value }
        val content = listOf(mapOf("alg" to "HS256"), payload).joinToString(".") { encode(mapper.writeValueAsBytes(it)) }
        return "$content.${weakSignature(content)}"
    }

    private fun weakSignature(content: String): String {
        val mac = Mac.getInstance(HMAC).apply { init(SecretKeySpec(WEAK_KEY.toByteArray(), HMAC)) }
        return encode(mac.doFinal(content.toByteArray()))
    }

    private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private companion object {
        const val HMAC = "HmacSHA256"
        const val WEAK_KEY = "sunshine"
        val CLAIMS: MappedJwtClaimSetConverter = MappedJwtClaimSetConverter.withDefaults(emptyMap())
    }
}

/** Вход по токену без подписи. Возможен только при включённом дефекте. */
fun Authentication.isUnsigned(): Boolean = "none".equals((credentials as? Jwt)?.headers?.get("alg") as? String, ignoreCase = true)
