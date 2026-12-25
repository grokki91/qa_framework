package qa.polygon

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import qa.polygon.support.Shop

@DisplayName("Каталог")
class CatalogTest {

    @ParameterizedTest(name = "q = {0}")
    @ValueSource(strings = ["кружка", "КРУЖКА", "руж"])
    @DisplayName("CAT-5: поиск не зависит от регистра")
    fun searchIgnoresCase(query: String) {
        val names = Shop.anonymous().queryParam("q", query).get("/products")
            .then().statusCode(200).extract().path<List<String>>("content.name")

        assertThat(names).hasSize(2).allMatch { it.startsWith("Кружка") }
    }

    @ParameterizedTest(name = "size = {0}")
    @ValueSource(ints = [0, -1, 101])
    @DisplayName("CAT-1: размер страницы ограничен")
    fun pageSizeIsLimited(size: Int) {
        val response = Shop.anonymous().queryParam("size", size).get("/products")

        assertThat(response.statusCode).isEqualTo(400)
        assertThat(response.path<String>("code")).isEqualTo("VALIDATION_ERROR")
    }

    // Что ещё проверить: обход страниц (CAT-2), границы цены (CAT-3), сортировку (CAT-4), ошибки (CAT-6)
}
