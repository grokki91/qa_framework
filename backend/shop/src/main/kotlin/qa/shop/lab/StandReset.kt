package qa.shop.lab

import org.springframework.stereotype.Service
import qa.lab.core.TopicCleaner
import qa.lab.core.Topics

/** Возвращает магазин к началу занятия: данные в базе и топики Kafka. */
@Service
class StandReset(private val seeder: DataSeeder, private val topics: TopicCleaner) {

    fun reset() {
        seeder.reset()
        topics.purge(Topics.ORDERS, Topics.SUPPLIES, Topics.SUPPLIES_DLT, Topics.DELIVERY_EVENTS)
    }
}
