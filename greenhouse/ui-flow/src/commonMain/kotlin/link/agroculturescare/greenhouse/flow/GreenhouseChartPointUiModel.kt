package link.agroculturescare.greenhouse.flow

import androidx.compose.runtime.Immutable
import link.agroculturescare.greenhouse.model.GreenhouseMetric

@Immutable
data class GreenhouseChartPointUiModel(
    val metric: GreenhouseMetric,
    val time: String,
    val value: Float?,
    val measuredAtMillis: Long? = null,
)
