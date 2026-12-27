package qa.shop.users

import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import qa.lab.core.LabBus
import qa.lab.core.SecurityFaults
import qa.shop.common.ApiException
import qa.shop.common.notFound
import qa.shop.config.Secured
import java.util.UUID

@RestController
@RequestMapping("/api/v1/users")
@Tag(name = "Профиль")
class AvatarController(private val jdbc: JdbcClient, private val lab: LabBus) {

    private class Avatar(val type: String, val data: ByteArray)

    @PostMapping("/me/avatar", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Secured
    fun upload(@AuthenticationPrincipal user: User, @RequestPart file: MultipartFile) {
        val data = file.bytes
        // Дефект: тип берётся из запроса, а содержимое никто не смотрит
        val type = if (lab.isFaultOn(SecurityFaults.UPLOAD_TYPE_TRUSTED)) file.contentType else imageType(data)
        if (type == null) throw ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_IMAGE", "Нужна картинка PNG или JPEG")
        jdbc.sql(
            """
            INSERT INTO avatars (user_id, content_type, data) VALUES (:user, :type, :data)
            ON CONFLICT (user_id) DO UPDATE SET content_type = excluded.content_type, data = excluded.data
            """
        ).param("user", user.id).param("type", type).param("data", data).update()
    }

    @GetMapping("/{id}/avatar")
    fun view(@PathVariable id: UUID): ResponseEntity<ByteArray> {
        val avatar = jdbc.sql("SELECT content_type, data FROM avatars WHERE user_id = :id").param("id", id)
            .query { row, _ -> Avatar(row.getString("content_type"), row.getBytes("data")) }.optional().orElse(null)
            ?: throw notFound("AVATAR_NOT_FOUND", "Аватара нет")
        return ResponseEntity.ok().header("Content-Type", avatar.type).body(avatar.data)
    }

    /** Тип по первым байтам файла: имя и заголовок придумывает отправитель. */
    private fun imageType(data: ByteArray): String? = when {
        data.startsWith(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> MediaType.IMAGE_PNG_VALUE
        data.startsWith(0xFF, 0xD8, 0xFF) -> MediaType.IMAGE_JPEG_VALUE
        else -> null
    }

    private fun ByteArray.startsWith(vararg signature: Int) =
        size >= signature.size && signature.indices.all { this[it] == signature[it].toByte() }
}
