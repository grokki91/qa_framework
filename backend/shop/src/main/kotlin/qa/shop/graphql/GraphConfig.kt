package qa.shop.graphql

import graphql.ErrorClassification
import graphql.ExecutionResult
import graphql.GraphQLContext
import graphql.GraphQLError
import graphql.GraphqlErrorBuilder
import graphql.analysis.MaxQueryDepthInstrumentation
import graphql.execution.AbortExecutionException
import graphql.execution.CoercedVariables
import graphql.execution.ExecutionContext
import graphql.execution.instrumentation.InstrumentationContext
import graphql.execution.instrumentation.InstrumentationState
import graphql.execution.instrumentation.SimpleInstrumentationContext
import graphql.execution.instrumentation.SimplePerformantInstrumentation
import graphql.execution.instrumentation.parameters.InstrumentationExecuteOperationParameters
import graphql.language.Field
import graphql.language.FloatValue
import graphql.language.IntValue
import graphql.language.Value
import graphql.schema.Coercing
import graphql.schema.CoercingParseLiteralException
import graphql.schema.CoercingParseValueException
import graphql.schema.DataFetchingEnvironment
import graphql.schema.GraphQLScalarType
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.graphql.execution.DataFetcherExceptionResolverAdapter
import org.springframework.graphql.execution.ErrorType
import org.springframework.graphql.execution.RuntimeWiringConfigurer
import org.springframework.graphql.server.WebGraphQlInterceptor
import org.springframework.graphql.server.WebGraphQlRequest
import org.springframework.graphql.server.WebGraphQlResponse
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.validation.BindException
import qa.lab.core.EvidenceType
import qa.lab.core.LabBus
import qa.lab.core.ProtocolFaults
import qa.shop.common.ApiException
import qa.shop.common.unauthorized
import qa.shop.users.User
import reactor.core.publisher.Mono
import java.math.BigDecimal
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/** Кто спрашивает и сколько выборок из базы понадобилось. Живёт один запрос. */
class GraphRequest(val user: User?) {

    val dbQueries = AtomicInteger()

    fun requireUser(): User = user ?: throw unauthorized("UNAUTHORIZED", "Нужен действующий access-токен")

    companion object {
        const val KEY = "graph"
    }
}

@Component
class GraphRequestInterceptor : WebGraphQlInterceptor {

    override fun intercept(request: WebGraphQlRequest, chain: WebGraphQlInterceptor.Chain): Mono<WebGraphQlResponse> {
        val graph = GraphRequest(SecurityContextHolder.getContext().authentication?.principal as? User)
        request.configureExecutionInput { _, builder -> builder.graphQLContext(mapOf(GraphRequest.KEY to graph)).build() }
        return chain.next(request).map { response ->
            response.transform { it.extensions(mapOf("dbQueries" to graph.dbQueries.get())) }
        }
    }
}

/** Ошибки получают те же коды, что и в REST API. */
@Component
class GraphErrors : DataFetcherExceptionResolverAdapter() {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun resolveToSingleError(ex: Throwable, env: DataFetchingEnvironment): GraphQLError = when (ex) {
        is ApiException -> error(env, ErrorType.entries.find { it.name == ex.status.name } ?: ErrorType.BAD_REQUEST, ex.code, ex.message)
        is BindException -> error(env, ErrorType.BAD_REQUEST, "VALIDATION_ERROR", "Неверное значение аргумента")
        else -> {
            log.error("Unexpected error", ex)
            error(env, ErrorType.INTERNAL_ERROR, "INTERNAL_ERROR", "Внутренняя ошибка сервера")
        }
    }

    private fun error(env: DataFetchingEnvironment, type: ErrorClassification, code: String, message: String): GraphQLError =
        GraphqlErrorBuilder.newError(env).errorType(type).message("%s", message).extensions(mapOf("code" to code)).build()
}

/** Не даёт одним запросом бесконечно ходить по кругу «товар → отзыв → товар». */
@Component
class DepthLimit(private val lab: LabBus) : SimplePerformantInstrumentation() {

    private val limit = object : MaxQueryDepthInstrumentation(MAX_DEPTH, { exceeded() }) {
        override fun mkAbortException(depth: Int, maxDepth: Int) = TooDeep(depth)
    }

    private class TooDeep(depth: Int) : AbortExecutionException("Глубина запроса $depth больше допустимой: $MAX_DEPTH") {
        override fun getExtensions(): Map<String, Any> = mapOf("code" to "QUERY_TOO_DEEP")
    }

    override fun beginExecuteOperation(
        parameters: InstrumentationExecuteOperationParameters, state: InstrumentationState?,
    ): InstrumentationContext<ExecutionResult>? =
        if (isIntrospection(parameters.executionContext)) SimpleInstrumentationContext.noOp()
        else limit.beginExecuteOperation(parameters, state)

    private fun exceeded(): Boolean {
        if (!lab.isFaultOn(ProtocolFaults.NO_DEPTH_LIMIT)) return true
        lab.recordEvidence(EvidenceType.DEEP_QUERY)
        return false
    }

    /** Запрос схемы глубже лимита, а без него не работают GraphiQL и Postman. */
    private fun isIntrospection(context: ExecutionContext): Boolean =
        context.operationDefinition.selectionSet.selections.all { it is Field && it.name.startsWith("__") }

    private companion object {
        const val MAX_DEPTH = 8
    }
}

@Configuration
class GraphConfig {

    @Bean
    fun decimalScalar() = RuntimeWiringConfigurer {
        it.scalar(GraphQLScalarType.newScalar().name("Decimal").description("Десятичное число").coercing(DecimalCoercing).build())
    }

    private object DecimalCoercing : Coercing<BigDecimal, BigDecimal> {

        override fun serialize(result: Any, context: GraphQLContext, locale: Locale): BigDecimal = result as BigDecimal

        override fun parseValue(input: Any, context: GraphQLContext, locale: Locale): BigDecimal =
            input.toString().toBigDecimalOrNull() ?: throw CoercingParseValueException("Ожидается число")

        override fun parseLiteral(input: Value<*>, variables: CoercedVariables, context: GraphQLContext, locale: Locale): BigDecimal =
            when (input) {
                is IntValue -> input.value.toBigDecimal()
                is FloatValue -> input.value
                else -> throw CoercingParseLiteralException("Ожидается число")
            }
    }
}
