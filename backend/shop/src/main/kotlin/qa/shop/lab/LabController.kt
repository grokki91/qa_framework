package qa.shop.lab

import io.swagger.v3.oas.annotations.Hidden
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import qa.shop.common.notFound
import qa.shop.config.ShopProperties
import java.security.MessageDigest

/** Служебный вход тренажёра. Без верного токена выглядит как несуществующий адрес. */
@RestController
@RequestMapping("/internal/lab")
@Hidden
class LabController(private val seeder: DataSeeder, private val properties: ShopProperties) {

    @PostMapping("/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun reset(@RequestHeader("X-Lab-Token", required = false) token: String?) {
        val valid = token != null && MessageDigest.isEqual(token.toByteArray(), properties.lab.token.toByteArray())
        if (!valid) throw notFound("NOT_FOUND", "Ресурс не найден")
        seeder.reset()
    }
}

@Component
class InitialSeed(private val seeder: DataSeeder) : ApplicationRunner {
    override fun run(args: ApplicationArguments) = seeder.seedIfEmpty()
}
