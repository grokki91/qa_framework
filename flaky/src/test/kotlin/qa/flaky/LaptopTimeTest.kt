package qa.flaky

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

/** Задание «Работает на моём ноутбуке». У автора зелёный всегда. */
class LaptopTimeTest {

    @Test
    @DisplayName("DB-3: время старого заказа не меняется при переносе")
    fun archivedOrderKeepsItsTime() {
        val admin = Shop.tokenOf("admin@qa.local")
        Shop.authorized(admin).post("/admin/archive/migration").then().statusCode(200)

        val orderedAt = Shop.authorized(admin).queryParam("email", "client1@old.qa.local").get("/admin/archive")
            .then().statusCode(200).extract().path<String>("[0].orderedAt")

        // В старой программе заказ A-00001 сделан 1 января 2023 года в 07:13
        val local = OffsetDateTime.parse(orderedAt).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime()
        assertThat(local).isEqualTo(LocalDateTime.of(2023, 1, 1, 7, 13))
    }
}
