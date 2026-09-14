package link.agroculturescare.scan.flow

import androidx.compose.runtime.Immutable
import link.agroculturescare.scan.domain.DetectedDisease

@Immutable
data class ScanViewState(
    val candidate: DetectedDisease? = null,
    val errorMessage: String? = null
)
