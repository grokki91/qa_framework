package qa.lab.core

import org.apache.kafka.clients.admin.Admin
import org.apache.kafka.clients.admin.ListOffsetsResult
import org.apache.kafka.clients.admin.OffsetSpec
import org.apache.kafka.clients.admin.RecordsToDelete
import org.apache.kafka.common.KafkaFuture
import org.apache.kafka.common.TopicPartition
import org.springframework.kafka.core.KafkaAdmin
import java.util.concurrent.TimeUnit

/** Опустошает топики перед новым занятием: читая топик с начала, вы увидите только свои события. */
class TopicCleaner(private val kafka: KafkaAdmin) {

    fun purge(vararg topics: String) {
        Admin.create(kafka.configurationProperties).use { admin ->
            val partitions = admin.describeTopics(topics.toList()).allTopicNames().await()
                .flatMap { (topic, info) -> info.partitions().map { TopicPartition(topic, it.partition()) } }
            val ends: Map<TopicPartition, ListOffsetsResult.ListOffsetsResultInfo> =
                admin.listOffsets(partitions.associateWith { OffsetSpec.latest() }).all().await()
            admin.deleteRecords(ends.mapValues { RecordsToDelete.beforeOffset(it.value.offset()) }).all().get(10, TimeUnit.SECONDS)
        }
    }

    private fun <T : Any> KafkaFuture<T>.await(): T = get(10, TimeUnit.SECONDS)
}
