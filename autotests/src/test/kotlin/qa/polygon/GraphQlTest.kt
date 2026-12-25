package qa.polygon

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import qa.polygon.support.Shop

@DisplayName("GraphQL: витрина")
class GraphQlTest {

    @Test
    @DisplayName("GQL-2: ошибка одного поля не мешает соседнему")
    fun oneFailedFieldKeepsOthers() {
        val response = Shop.graphql("{ found: product(id: 3) { name } missing: product(id: 999) { name } }")

        // Статус 200 ничего не доказывает: в GraphQL об ошибке говорит поле errors
        assertThat(response.statusCode).isEqualTo(200)
        assertThat(response.path<String>("data.found.name")).isEqualTo("Мышь Iskra")
        assertThat(response.path<Any?>("data.missing")).isNull()
        assertThat(response.path<List<String>>("errors.extensions.code")).containsExactly("PRODUCT_NOT_FOUND")
    }

    // Что ещё проверить: ошибки мутаций (GQL-2), обход страниц (GQL-3), доступ через вложенные поля (GQL-4),
    // глубину запроса (GQL-5), число выборок (GQL-6)
}
