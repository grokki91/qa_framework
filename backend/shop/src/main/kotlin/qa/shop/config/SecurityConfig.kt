package qa.shop.config

import jakarta.servlet.DispatcherType
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.convert.converter.Converter
import org.springframework.http.HttpMethod
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.authorization.AuthorizationDecision
import org.springframework.security.authorization.AuthorizationManager
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.access.intercept.RequestAuthorizationContext
import qa.lab.core.LabBus
import qa.lab.core.SecurityFaults
import qa.shop.common.ProblemWriter
import qa.shop.users.Role
import qa.shop.users.User
import qa.shop.users.UserRepository
import java.util.UUID

@Configuration
class SecurityConfig(private val lab: LabBus) {

    @Bean
    fun passwordEncoder(): PasswordEncoder = BCryptPasswordEncoder()

    @Bean
    fun securityFilterChain(http: HttpSecurity, users: UserRepository, problems: ProblemWriter): SecurityFilterChain {
        http
            // API работает только с Bearer-токеном и не использует cookie, поэтому CSRF здесь неприменим
            .csrf { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests {
                it.requestMatchers("/api/v1/auth/**").permitAll()
                it.requestMatchers(HttpMethod.GET, "/api/v1/products/**", "/api/v1/categories").permitAll()
                // Отзывы пишут покупатели, а не только администратор
                it.requestMatchers(HttpMethod.POST, "/api/v1/products/*/reviews").authenticated()
                it.requestMatchers("/api/v1/admin/customers").access(customerListAccess())
                it.requestMatchers("/api/v1/products/**", "/api/v1/admin/**").hasRole("ADMIN")
                it.requestMatchers(HttpMethod.PATCH, "/api/v1/orders/*/status").hasAnyRole("SUPPORT", "ADMIN")
                it.requestMatchers("/api/v1/support/**").hasAnyRole("SUPPORT", "ADMIN")
                it.requestMatchers(HttpMethod.GET, "/api/v1/app/config", "/storefront/**", "/api/v1/documents", "/api/v1/shared-orders/*", "/api/v1/users/*/avatar").permitAll()
                // Продолжение уже проверенного запроса: так Spring завершает поток SSE
                it.dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                // Здесь доступ проверяется внутри: GraphQL, SOAP и чат сообщают об отказе по-своему
                it.requestMatchers("/graphql", "/graphiql", "/ws/**", "/chat").permitAll()
                it.requestMatchers("/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**", "/v3/api-docs.yaml").permitAll()
                it.requestMatchers("/actuator/health", "/actuator/prometheus", "/actuator/logfile", "/internal/lab/**", "/error").permitAll()
                it.anyRequest().authenticated()
            }
            .oauth2ResourceServer {
                it.jwt { jwt -> jwt.jwtAuthenticationConverter(currentUserConverter(users)) }
                it.authenticationEntryPoint(problems::unauthorized)
                it.accessDeniedHandler(problems::forbidden)
            }
            .exceptionHandling {
                it.authenticationEntryPoint(problems::unauthorized)
                it.accessDeniedHandler(problems::forbidden)
            }
        return http.build()
    }

    private fun customerListAccess() = AuthorizationManager<RequestAuthorizationContext> { authentication, _ ->
        val user = authentication.get()?.principal as? User
        // Дефект: проверяется только вход, а роль забыта
        AuthorizationDecision(user != null && (user.role == Role.ADMIN || lab.isFaultOn(SecurityFaults.ADMIN_LIST_OPEN)))
    }

    /** Роль берётся из базы, а не из токена: смена роли действует сразу, а удалённый пользователь получает 401. */
    private fun currentUserConverter(users: UserRepository) = Converter<Jwt, AbstractAuthenticationToken> { jwt ->
        val id = runCatching { UUID.fromString(jwt.subject) }.getOrNull()
        val user = id?.let(users::findById) ?: throw InvalidBearerTokenException("Unknown user")
        // Токен лежит в details: credentials Spring стирает сразу после входа
        UsernamePasswordAuthenticationToken(user, null, listOf(SimpleGrantedAuthority("ROLE_${user.role}"))).apply { details = jwt }
    }
}
