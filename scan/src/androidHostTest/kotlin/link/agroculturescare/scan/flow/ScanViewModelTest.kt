package link.agroculturescare.scan.flow

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import link.agroculturescare.scan.domain.DetectedDisease
import link.agroculturescare.scan.domain.LeafDetectionResult
import org.junit.Test

internal class ScanViewModelTest {
    private val viewModel by lazy { ScanViewModel() }

    @Test
    fun whenCapturePressedTwiceThenOnlyOneFrameIsRequested() {
        var requests = 0
        viewModel.onCaptureRequested { requests++; true }
        viewModel.onCaptureRequested { requests++; true }

        assertEquals(1, requests)
        assertEquals(ScanStatus.Capturing, viewModel.viewState.value.status)
    }

    @Test
    fun whenDiseaseArrivesThenDiagnosisStartsOnceAndLaterFramesAreIgnored() = runBlocking {
        val enabled = ScanViewModel(automaticDiagnosisEnabled = true)
        val disease = DetectedDisease("Фитофтороз", 0.95f)
        enabled.onCaptureRequested { true }
        enabled.onUIEvent(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.Disease(disease)))
        enabled.onUIEvent(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.Healthy))
        enabled.onCaptureRequested { error("Повторный запрос не допускается") }

        assertEquals(ScanStatus.Diagnosing, enabled.viewState.value.status)
        assertEquals(ScanEffect.DiagnoseDisease(disease.name), enabled.effects.first())
    }

    @Test
    fun whenDefaultCameraPredictsDiseaseThenNoRagIsStarted() = runBlocking {
        val disease = DetectedDisease("Фитофтороз", 0.999f)
        viewModel.onCaptureRequested { true }
        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.Disease(disease)))
        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.Disease(disease)))

        assertEquals(ScanStatus.Candidate, viewModel.viewState.value.status)
        assertEquals(disease, viewModel.viewState.value.candidate)
        assertEquals(null, withTimeoutOrNull(100) { viewModel.effects.first() })

        viewModel.onCaptureRequested { true }
        assertEquals(ScanStatus.Capturing, viewModel.viewState.value.status)
        assertEquals(null, viewModel.viewState.value.candidate)
    }

    @Test
    fun whenCandidateIsConfirmedThenExactlyOneRagEventIsSent() = runBlocking {
        val disease = DetectedDisease("Фитофтороз", 0.999f)
        viewModel.onUIEvent(ScanUIEvent.OnConfirmCandidate)
        assertEquals(null, withTimeoutOrNull(100) { viewModel.effects.first() })

        viewModel.onCaptureRequested { true }
        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.Disease(disease)))
        assertEquals(ScanStatus.Candidate, viewModel.viewState.value.status)
        viewModel.onUIEvent(ScanUIEvent.OnConfirmCandidate)
        viewModel.onUIEvent(ScanUIEvent.OnConfirmCandidate)
        viewModel.onCaptureRequested { error("Нельзя снимать во время запуска RAG") }

        assertEquals(ScanStatus.Diagnosing, viewModel.viewState.value.status)
        assertEquals(null, viewModel.viewState.value.candidate)
        assertEquals(ScanEffect.DiagnoseDisease(disease.name), viewModel.effects.first())
        assertEquals(null, withTimeoutOrNull(100) { viewModel.effects.first() })
    }

    @Test
    fun whenHealthyOrUncertainIsShownThenConfirmationDoesNotStartRag() = runBlocking {
        for (result in listOf(LeafDetectionResult.Healthy, LeafDetectionResult.Uncertain)) {
            viewModel.onCaptureRequested { true }
            viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(result))
            viewModel.onUIEvent(ScanUIEvent.OnConfirmCandidate)
        }
        assertEquals(ScanStatus.Uncertain, viewModel.viewState.value.status)
        assertEquals(null, withTimeoutOrNull(100) { viewModel.effects.first() })
    }

    @Test
    fun whenFrameRejectedThenRetryCanCaptureAnotherFrame() {
        viewModel.onCaptureRequested { true }
        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.InputRejected(0.1f)))
        assertEquals(ScanStatus.InputRejected, viewModel.viewState.value.status)

        viewModel.onCaptureRequested { true }
        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.Healthy))

        assertEquals(ScanStatus.Healthy, viewModel.viewState.value.status)
    }

    @Test
    fun whenConfidenceIsInsufficientThenNoDiagnosisIsShown() {
        viewModel.onCaptureRequested { true }
        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.Uncertain))
        assertEquals(ScanStatus.Uncertain, viewModel.viewState.value.status)
    }

    @Test
    fun whenModelIsUnavailableThenUserIsInformed() {
        viewModel.onCaptureRequested { true }
        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.ModelUnavailable))
        assertEquals(ScanStatus.ModelUnavailable, viewModel.viewState.value.status)
    }

    @Test
    fun whenCameraFailsThenRetryRebindsAndAllowsNewCapture() {
        viewModel.onCaptureRequested { true }
        viewModel.onUIEvent(ScanUIEvent.OnCameraFailed(IllegalStateException("camera failed")))
        assertEquals("camera failed", viewModel.viewState.value.errorMessage)
        viewModel.onCaptureRequested { error("Не должен запускать, пока ошибка показана") }

        viewModel.onUIEvent(ScanUIEvent.OnRetryCamera)
        assertEquals(1, viewModel.viewState.value.cameraRetryKey)
        assertEquals(null, viewModel.viewState.value.errorMessage)
        viewModel.onCaptureRequested { true }
        assertEquals(ScanStatus.Capturing, viewModel.viewState.value.status)
    }

    @Test
    fun whenAnalyzeFailsThenErrorReplacesProgress() {
        viewModel.onCaptureRequested { true }
        viewModel.onUIEvent(ScanUIEvent.OnAnalysisFailed(IllegalStateException("inference failed")))
        assertEquals(ScanStatus.Idle, viewModel.viewState.value.status)
        assertEquals("inference failed", viewModel.viewState.value.errorMessage)
    }

    @Test
    fun whenCaptureCannotBeArmedThenProgressIsCleared() {
        viewModel.onCaptureRequested { false }
        assertEquals(ScanStatus.Idle, viewModel.viewState.value.status)
        assertTrue(viewModel.viewState.value.errorMessage?.contains("Камера не готова") == true)
    }

    @Test
    fun whenPreviewStopsThenLateFrameCannotStartDiagnosis() {
        viewModel.onCaptureRequested { true }
        viewModel.onUIEvent(ScanUIEvent.OnStopScanning)
        viewModel.onUIEvent(
            ScanUIEvent.OnFrameAnalyzed(
                LeafDetectionResult.Disease(DetectedDisease("Фитофтороз", 0.95f))
            )
        )
        assertEquals(ScanStatus.Idle, viewModel.viewState.value.status)
        assertFalse(viewModel.viewState.value.status == ScanStatus.Diagnosing)
    }

    @Test
    fun whenDiagnosisScreenResetsThenCameraCanScanAgain() = runBlocking {
        val enabled = ScanViewModel(automaticDiagnosisEnabled = true)
        enabled.onCaptureRequested { true }
        enabled.onUIEvent(
            ScanUIEvent.OnFrameAnalyzed(
                LeafDetectionResult.Disease(DetectedDisease("Фитофтороз", 0.95f))
            )
        )
        assertEquals(ScanStatus.Diagnosing, enabled.viewState.value.status)
        enabled.onUIEvent(ScanUIEvent.OnStopScanning)
        assertEquals(ScanStatus.Diagnosing, enabled.viewState.value.status)

        enabled.onUIEvent(ScanUIEvent.OnResetScan)
        enabled.onCaptureRequested { true }
        assertEquals(ScanStatus.Capturing, enabled.viewState.value.status)
    }
}
