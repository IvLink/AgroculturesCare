package link.agroculturescare.history.model

import kotlin.time.Instant

data class ObservationWindowQuery(
    val fromInclusive: Instant?,
    val untilExclusive: Instant?,
    val result: ObservationResult?,
    val limit: Int,
)
