package qa.shop.config

import io.swagger.v3.oas.annotations.enums.SecuritySchemeType
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.security.SecurityScheme
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.info.Info
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

const val BEARER = "bearer"

@Configuration
@SecurityScheme(name = BEARER, type = SecuritySchemeType.HTTP, scheme = "bearer", bearerFormat = "JWT")
class OpenApiConfig {

    @Bean
    fun openApi(): OpenAPI = OpenAPI().info(
        Info()
            .title("QA-полигон: магазин")
            .version("v1")
            .description(
                "REST API учебного маркетплейса. Ожидаемое поведение описано в разделе «Спецификация» тренажёра. " +
                    "Чтобы вызывать закрытые методы, получите accessToken через POST /auth/login и нажмите Authorize."
            )
    )
}

@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@SecurityRequirement(name = BEARER)
annotation class Secured
