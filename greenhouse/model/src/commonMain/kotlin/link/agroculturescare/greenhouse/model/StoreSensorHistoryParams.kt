package link.agroculturescare.greenhouse.model

import kotlin.time.Instant

data class StoreSensorHistoryParams(
    val origin: MeasurementOrigin,
    val scenario: GreenhouseScenario,
    val samples: List<GreenhouseSample>,
    val since: Instant,
    val until: Instant,
    val sourceKey: String? = null,
)
