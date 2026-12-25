package qa.shop.lab

import org.springframework.stereotype.Service
import qa.lab.core.TopicCleaner
import qa.lab.core.Topics
import qa.shop.warehouse.StockWatchers

/** Возвращает магазин к началу занятия: данные в базе, топики Kafka и потоки gRPC. */
@Service
class StandReset(private val seeder: DataSeeder, private val topics: TopicCleaner, private val watchers: StockWatchers) {

    fun reset() {
        watchers.closeAll()
        seeder.reset()
        topics.purge(Topics.ORDERS, Topics.SUPPLIES, Topics.SUPPLIES_DLT, Topics.DELIVERY_EVENTS)
    }
}
