package qa.shop.links

import com.sun.net.httpserver.HttpServer
import org.springframework.beans.factory.DisposableBean
import org.springframework.stereotype.Component
import qa.lab.core.FlagName
import qa.lab.core.LabBus
import qa.shop.config.ShopProperties
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * Служебная страница настроек. Слушает только 127.0.0.1 внутри контейнера, поэтому снаружи не видна,
 * а пароля у неё нет: авторы решили, что своим можно доверять.
 */
@Component
class InternalSettings(lab: LabBus, properties: ShopProperties) : DisposableBean {

    private val server: HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), properties.internalPort), 0).apply {
        createContext("/") { exchange ->
            val body = """{"environment": "production", "adminKey": "${lab.flag(FlagName.CURIOUS_SERVER) ?: "ak_test_0000000000"}"}""".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        start()
    }

    val port: Int get() = server.address.port

    override fun destroy() = server.stop(0)
}
