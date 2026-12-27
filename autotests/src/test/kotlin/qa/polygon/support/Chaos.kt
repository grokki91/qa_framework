package qa.polygon.support

import io.restassured.RestAssured.given
import io.restassured.http.ContentType

/**
 * Портит связь между сервисами через Toxiproxy. Связи: `delivery` (магазин → доставка), `kafka` (магазин → Kafka),
 * `rabbitmq` (доставка → RabbitMQ). После блока всё чинится, даже если тест упал.
 */
object Chaos {

    private val url = System.getenv("TOXIPROXY_URL") ?: "http://localhost:8474"

    /** Связи нет: соединения рвутся сразу. */
    fun broken(link: String, block: () -> Unit) = spoiled("/proxies/$link", mapOf("enabled" to false), block)

    /** Каждый ответ задерживается. Это не то же самое, что обрыв, и ломает обычно другое. */
    fun slow(link: String, milliseconds: Int, block: () -> Unit) =
        spoiled("/proxies/$link/toxics", mapOf("type" to "latency", "attributes" to mapOf("latency" to milliseconds)), block)

    private fun spoiled(path: String, body: Any, block: () -> Unit) {
        given().contentType(ContentType.JSON).body(body).post("$url$path").then().statusCode(200)
        try {
            block()
        } finally {
            given().post("$url/reset").then().statusCode(204)
        }
    }
}
