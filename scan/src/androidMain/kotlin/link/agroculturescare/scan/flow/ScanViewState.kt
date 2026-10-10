package link.agroculturescare.scan.flow

import androidx.compose.runtime.Immutable
import link.agroculturescare.scan.domain.DetectedDisease

@Immutable
data class ScanViewState(
    val status: ScanStatus = ScanStatus.Idle,
    val candidate: DetectedDisease? = null,
    val errorMessage: String? = null,
    val cameraRetryKey: Int = 0,
    val savedObservationId: String? = null,
    val historySaveFailed: Boolean = false,
)
