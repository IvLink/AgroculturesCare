package link.agroculturescare.history.model

data class ObservationQuery(
    val period: ObservationPeriod = ObservationPeriod.ALL,
    val result: ObservationResult? = null,
    val limit: Int = 200,
)
