package qa.shop.config

import io.swagger.v3.oas.annotations.Hidden
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import qa.lab.core.AppFaults
import qa.lab.core.LabBus
import qa.shop.common.sha256

/** Сообщает Android-приложению, какие его дефекты включены. Вместо названий — отпечатки, чтобы ответ не был подсказкой. */
@RestController
@Hidden
class AppConfigController(private val lab: LabBus) {

    @GetMapping("/api/v1/app/config")
    fun config(): List<String> = (lab.activeFaults() intersect AppFaults.ALL).map { sha256(it).take(8) }.sorted()
}
