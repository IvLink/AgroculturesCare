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
        enabled.onUIEvent(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.Healthy(0.97f)))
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
        for (result in listOf(LeafDetectionResult.Healthy(0.94f), LeafDetectionResult.Uncertain(0.73f))) {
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
        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.Healthy(0.96f)))

        assertEquals(ScanStatus.Healthy, viewModel.viewState.value.status)
    }

    @Test
    fun whenConfidenceIsInsufficientThenNoDiagnosisIsShown() {
        viewModel.onCaptureRequested { true }
        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.Uncertain(0.71f)))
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
    fun whenAnyPersistableResultIsSavedThenExactIdAndResultStateAreRetained() {
        val disease = DetectedDisease("Фитофтороз", 0.9375f, "late_blight")
        val results = listOf(LeafDetectionResult.Disease(disease), LeafDetectionResult.Healthy(0.96875f),
            LeafDetectionResult.Uncertain(0.8125f), LeafDetectionResult.InputRejected(0.125f))
        results.forEachIndexed { index, result ->
            val vm = ScanViewModel()
            vm.onCaptureRequested { true }
            vm.onUIEvent(ScanUIEvent.OnFrameAnalyzed(result))
            val displayed = vm.viewState.value
            val id = "saved-capture-$index"
            vm.onUIEvent(ScanUIEvent.OnObservationSaved(id))
            assertEquals(displayed.copy(savedObservationId = id, historySaveFailed = false), vm.viewState.value)
        }
    }

    @Test
    fun whenSaveFailsThenSeparateHistoryErrorKeepsCandidateAndDoesNotBlockExplicitRecommendations() = runBlocking {
        val disease = DetectedDisease("Мозаика", 0.96875f, "mosaic_virus")
        viewModel.onCaptureRequested { true }
        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.Disease(disease)))
        viewModel.onUIEvent(ScanUIEvent.OnObservationSaveFailed)
        assertEquals(ScanViewState(status = ScanStatus.Candidate, candidate = disease, historySaveFailed = true), viewModel.viewState.value)
        viewModel.onUIEvent(ScanUIEvent.OnConfirmCandidate)
        assertEquals(ScanEffect.DiagnoseDisease("Мозаика"), viewModel.effects.first())
        assertEquals(ScanStatus.Diagnosing, viewModel.viewState.value.status)
        assertEquals(null, viewModel.viewState.value.errorMessage)
    }

    @Test
    fun whenSaveFailureIsFollowedBySuccessThenHistoryErrorClearsAndSuccessFollowedByFailureClearsId() {
        viewModel.onCaptureRequested { true }
        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.Healthy(0.9375f)))
        viewModel.onUIEvent(ScanUIEvent.OnObservationSaveFailed)
        assertEquals(ScanViewState(status = ScanStatus.Healthy, historySaveFailed = true), viewModel.viewState.value)
        viewModel.onUIEvent(ScanUIEvent.OnObservationSaved("recovered-id"))
        assertEquals(ScanViewState(status = ScanStatus.Healthy, savedObservationId = "recovered-id"), viewModel.viewState.value)
        viewModel.onUIEvent(ScanUIEvent.OnObservationSaveFailed)
        assertEquals(ScanViewState(status = ScanStatus.Healthy, historySaveFailed = true), viewModel.viewState.value)
    }

    @Test
    fun whenNewAttemptStartsThenPreviousSavedIdAndHistoryErrorBothReset() {
        viewModel.onCaptureRequested { true }
        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.Healthy(0.9375f)))
        viewModel.onUIEvent(ScanUIEvent.OnObservationSaved("previous-id"))
        viewModel.onCaptureRequested { true }
        assertEquals(ScanViewState(status = ScanStatus.Capturing), viewModel.viewState.value)
        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.Uncertain(0.6875f)))
        viewModel.onUIEvent(ScanUIEvent.OnObservationSaveFailed)
        viewModel.onCaptureRequested { true }
        assertEquals(ScanViewState(status = ScanStatus.Capturing), viewModel.viewState.value)
    }

    @Test
    fun whenSaveEventsArriveOutsidePersistableResultStatesThenTheyCannotMutateState() {
        val vm = ScanViewModel()
        fun assertIgnored() {
            val before = vm.viewState.value
            vm.onUIEvent(ScanUIEvent.OnObservationSaved("late-id"))
            vm.onUIEvent(ScanUIEvent.OnObservationSaveFailed)
            assertEquals(before, vm.viewState.value)
        }
        assertIgnored() // Idle
        vm.onCaptureRequested { true }
        assertIgnored() // Capturing: a previous capture's save must not decorate this attempt.
        vm.onUIEvent(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.ModelUnavailable))
        assertIgnored()
        vm.onCaptureRequested { true }
        vm.onUIEvent(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.Disease(DetectedDisease("Фитофтороз", 0.95f))))
        vm.onUIEvent(ScanUIEvent.OnConfirmCandidate)
        assertIgnored() // Diagnosing
        vm.onUIEvent(ScanUIEvent.OnResetScan)
        assertIgnored()
    }

    @Test
    fun whenPreviewStopsOrCameraRetriesThenSavedObservationStateClearsAndLateSaveIsIgnored() {
        listOf(ScanUIEvent.OnStopScanning, ScanUIEvent.OnRetryCamera, ScanUIEvent.OnResetScan).forEach { reset ->
            val vm = ScanViewModel()
            vm.onCaptureRequested { true }
            vm.onUIEvent(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.InputRejected(0.125f)))
            vm.onUIEvent(ScanUIEvent.OnObservationSaved("old-id"))
            vm.onUIEvent(reset)
            val expected = ScanViewState(cameraRetryKey = if (reset == ScanUIEvent.OnRetryCamera) 1 else 0)
            assertEquals(expected, vm.viewState.value)
            vm.onUIEvent(ScanUIEvent.OnObservationSaved("late-id"))
            vm.onUIEvent(ScanUIEvent.OnObservationSaveFailed)
            assertEquals(expected, vm.viewState.value)
        }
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
