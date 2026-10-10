package link.agroculturescare.greenhouse.flow

import androidx.compose.runtime.Immutable

@Immutable
data class GreenhouseForecastUiModel(
    val time: String,
    val temperature: String,
    val rainProbability: Int?,
)
