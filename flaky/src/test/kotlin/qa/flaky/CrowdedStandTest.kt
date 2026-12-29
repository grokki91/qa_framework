package qa.flaky

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/** Задание «Тесно на стенде». Падает по вторникам. */
class CrowdedStandTest {

    @Test
    @DisplayName("CAT-2: при листании каталога не теряются товары")
    fun pagesContainEveryProduct() {
        val ids = (0..2).flatMap { page ->
            Shop.anonymous().queryParam("page", page).queryParam("size", 10).get("/products")
                .then().statusCode(200).extract().path<List<Int>>("content.id")
        }

        assertThat(ids).doesNotHaveDuplicates()
        // В каталоге 24 товара
        assertThat(ids).hasSize(24)
    }
}
