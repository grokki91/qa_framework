package qa.lab.core

import io.micrometer.observation.ObservationPredicate
import org.springframework.http.server.observation.ServerRequestObservationContext

/** Проверки контейнера, сбор метрик и вызовы тренажёра в трассировку не попадают, как и в лог ([RequestLog]). */
fun withoutServiceCalls() = ObservationPredicate { _, context ->
    val path = (context as? ServerRequestObservationContext)?.carrier?.requestURI
    path == null || !(path.startsWith("/actuator") || path.startsWith("/internal"))
}
