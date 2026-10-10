package link.agroculturescare.scan.flow

import link.agroculturescare.scan.domain.LeafDetectionResult

sealed interface ScanUIEvent {
    data class OnFrameAnalyzed(val result: LeafDetectionResult) : ScanUIEvent
    data class OnAnalysisFailed(val error: Throwable) : ScanUIEvent
    data class OnCameraFailed(val error: Throwable) : ScanUIEvent
    data object OnConfirmCandidate : ScanUIEvent
    data object OnRetryCamera : ScanUIEvent
    data object OnStopScanning : ScanUIEvent
    data object OnResetScan : ScanUIEvent
    data class OnObservationSaved(val id: String) : ScanUIEvent
    object OnObservationSaveFailed : ScanUIEvent
}
