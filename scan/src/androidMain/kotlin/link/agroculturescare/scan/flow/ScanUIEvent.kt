package link.agroculturescare.scan.flow

import link.agroculturescare.scan.domain.DetectedDisease

sealed interface ScanUIEvent {
    data class OnFrameAnalyzed(val detection: DetectedDisease?) : ScanUIEvent
    data class OnAnalysisFailed(val error: Throwable) : ScanUIEvent
    data object OnConfirmDetection : ScanUIEvent
    data object OnDismissDetection : ScanUIEvent
    data object OnDismissError : ScanUIEvent
}
