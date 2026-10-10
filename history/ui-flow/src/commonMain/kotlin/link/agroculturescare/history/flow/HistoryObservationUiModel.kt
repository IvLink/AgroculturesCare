package link.agroculturescare.history.flow

import androidx.compose.runtime.Immutable
import link.agroculturescare.history.model.ObservationResult

@Immutable
data class HistoryObservationUiModel(
    val id: String,
    val result: ObservationResult,
    val capturedAt: String,
    val diseaseName: String?,
    val confidencePercent: Int?,
    val modelName: String,
)
