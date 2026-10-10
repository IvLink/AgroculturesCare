package link.agroculturescare.history.flow

import kotlinx.collections.immutable.toImmutableList
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import link.agroculturescare.history.model.Observation
import link.agroculturescare.history.model.ObservationResult
import kotlin.math.roundToInt

class HistoryUiMapperImpl(private val timeZone: TimeZone = TimeZone.currentSystemDefault()) : HistoryUiMapper {
    override fun map(observations: List<Observation>) = observations.map { observation ->
        val time = observation.capturedAt.toLocalDateTime(timeZone)
        val date = "${time.day.toString().padStart(2, '0')}.${(time.month.ordinal + 1).toString().padStart(2, '0')}.${time.year}"
        val model = if (observation.result == ObservationResult.INPUT_REJECTED) observation.modelId.substringBefore('|')
            else observation.modelId.substringAfterLast('|')
        HistoryObservationUiModel(
            observation.id, observation.result,
            "$date ${time.hour.toString().padStart(2, '0')}:${time.minute.toString().padStart(2, '0')}",
            observation.diseaseName, observation.confidence?.let { (it * 100).roundToInt() },
            model.substringBefore(":sha256:"),
        )
    }.toImmutableList()
}
