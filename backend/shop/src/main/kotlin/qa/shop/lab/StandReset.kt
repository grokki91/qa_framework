package qa.shop.lab

import org.springframework.stereotype.Service
import qa.lab.core.LogCleaner
import qa.lab.core.TopicCleaner
import qa.lab.core.Topics
import qa.shop.chat.ChatSocket
import qa.shop.config.LoadFaults
import qa.shop.config.ShopMetrics
import qa.shop.orders.OrderStreams
import qa.shop.warehouse.StockWatchers

/** Возвращает магазин к началу занятия: данные в базе, топики Kafka, метрики, лог и открытые соединения gRPC, SSE и чата. */
@Service
class StandReset(
    private val seeder: DataSeeder,
    private val topics: TopicCleaner,
    private val watchers: StockWatchers,
    private val streams: OrderStreams,
    private val chat: ChatSocket,
    private val load: LoadFaults,
    private val metrics: ShopMetrics,
    private val logs: LogCleaner,
) {

    fun reset() {
        watchers.closeAll()
        streams.closeAll()
        chat.closeAll()
        load.reset()
        seeder.reset()
        metrics.reset()
        topics.purge(Topics.ORDERS, Topics.SUPPLIES, Topics.SUPPLIES_DLT, Topics.DELIVERY_EVENTS)
        logs.clear()
    }
}
