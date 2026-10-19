package link.agroculturescare.greenhouse.flow

import androidx.compose.runtime.Immutable
import link.agroculturescare.greenhouse.model.GreenhouseMetric
import link.agroculturescare.greenhouse.model.SensorStatus

@Immutable
data class GreenhouseReadingUiModel(
    val metric: GreenhouseMetric,
    val value: String?,
    val measuredAt: String?,
    val status: SensorStatus,
    val raw: String? = null,
)
