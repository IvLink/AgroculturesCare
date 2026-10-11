package link.agroculturescare.scan.flow

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import link.agroculturescare.scan.domain.DetectedDisease
import link.agroculturescare.scan.domain.LeafDetectionResult
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.error.UIError
import org.junit.Test

internal class ScanViewModelTest {
    private val viewModel by lazy { ScanViewModel() }

    @Test
    fun `when analysis returns business warning then metadata survives and reset allows retry without camera rebind`() {
        viewModel.onUIEvent(ScanUIEvent.OnRetryCamera)
        viewModel.onUIEvent(ScanUIEvent.OnRetryCamera)
        viewModel.onCaptureRequested { true }
        val cause = IllegalStateException("detector cause")
        val warning = BusinessException.WarningException(cause, "analysis-id", "analysis-key", "Leaf analysis unavailable")

        viewModel.onUIEvent(ScanUIEvent.OnAnalysisFailed(warning))

        assertEquals(ScanViewState(uiError = UIError.Warning("Leaf analysis unavailable", "analysis-id", "analysis-key"), cameraRetryKey = 2),
            viewModel.viewState.value)
        assertEquals("Leaf analysis unavailable", viewModel.viewState.value.errorMessage)
        assertSame(cause, warning.cause)
        var requests = 0
        viewModel.onCaptureRequested { requests++; true }
        assertEquals(0, requests, "Capture stays guarded until the warning is reset")
        viewModel.onUIEvent(ScanUIEvent.OnResetScan)
        assertEquals(ScanViewState(cameraRetryKey = 2), viewModel.viewState.value)
        viewModel.onCaptureRequested { requests++; true }
        assertEquals(1, requests)
        assertEquals(ScanViewState(status = ScanStatus.Capturing, cameraRetryKey = 2), viewModel.viewState.value)
    }

    @Test
    fun `when camera returns known warning then mandatory blocker preserves metadata and retry increments rebind key`() {
        viewModel.onUIEvent(ScanUIEvent.OnRetryCamera)
        viewModel.onCaptureRequested { true }
        val cause = IllegalArgumentException("camera cause")
        val warning = BusinessException.WarningException(cause, "camera-id", "camera-key", "Camera unavailable")

        viewModel.onUIEvent(ScanUIEvent.OnCameraFailed(warning))

        assertEquals(ScanViewState(uiError = UIError.Blocking("Camera unavailable", "camera-id", "camera-key"), cameraRetryKey = 1),
            viewModel.viewState.value)
        assertEquals("Camera unavailable", viewModel.viewState.value.errorMessage)
        assertSame(cause, warning.cause)
        var requests = 0
        viewModel.onCaptureRequested { requests++; true }
        assertEquals(0, requests)
        viewModel.onUIEvent(ScanUIEvent.OnRetryCamera)
        assertEquals(ScanViewState(cameraRetryKey = 2), viewModel.viewState.value)
        viewModel.onCaptureRequested { requests++; true }
        assertEquals(1, requests)
        assertEquals(ScanViewState(status = ScanStatus.Capturing, cameraRetryKey = 2), viewModel.viewState.value)
    }

    @Test
    fun `when capture cannot arm then warning reset keeps existing camera binding and next capture can start`() {
        viewModel.onUIEvent(ScanUIEvent.OnRetryCamera)
        var requests = 0
        viewModel.onCaptureRequested { requests++; false }

        assertEquals(ScanViewState(uiError = UIError.Warning("Камера не готова. Попробуйте ещё раз."), cameraRetryKey = 1),
            viewModel.viewState.value)
        assertEquals(1, requests)
        viewModel.onUIEvent(ScanUIEvent.OnResetScan)
        assertEquals(ScanViewState(cameraRetryKey = 1), viewModel.viewState.value)
        viewModel.onCaptureRequested { requests++; true }
        assertEquals(2, requests)
        assertEquals(ScanViewState(status = ScanStatus.Capturing, cameraRetryKey = 1), viewModel.viewState.value)
    }

    @Test
    fun `when analysis failure is cancellation then it escapes without replacing capture state`() {
        viewModel.onCaptureRequested { true }
        val before = viewModel.viewState.value
        val cancellation = CancellationException("analysis cancelled")
        assertSame(cancellation, assertFailsWith<CancellationException> {
            viewModel.onUIEvent(ScanUIEvent.OnAnalysisFailed(cancellation))
        })
        assertEquals(before, viewModel.viewState.value)
    }

    @Test
    fun `when camera failure is cancellation then it escapes without presenting error`() {
        viewModel.onCaptureRequested { true }
        val before = viewModel.viewState.value
        val cancellation = CancellationException("camera cancelled")
        assertSame(cancellation, assertFailsWith<CancellationException> {
            viewModel.onUIEvent(ScanUIEvent.OnCameraFailed(cancellation))
        })
        assertEquals(before, viewModel.viewState.value)
    }

    @Test
    fun `when capture callback is cancelled then cancellation escapes instead of error text`() {
        val cancellation = CancellationException("capture cancelled")
        assertSame(cancellation, assertFailsWith<CancellationException> {
            viewModel.onCaptureRequested { throw cancellation }
        })
        assertEquals(ScanViewState(status = ScanStatus.Capturing), viewModel.viewState.value)
    }

    @Test
    fun `when analysis has fatal errors then originals escape and existing state survives`() {
        viewModel.onCaptureRequested { true }
        val before = viewModel.viewState.value
        listOf(Error("analysis fatal"), AssertionError("analysis invariant")).forEach { fatal ->
            assertSame(fatal, assertFailsWith<Error> { viewModel.onUIEvent(ScanUIEvent.OnAnalysisFailed(fatal)) })
            assertEquals(before, viewModel.viewState.value)
        }
    }

    @Test
    fun `when camera has fatal errors then originals escape and existing state survives`() {
        viewModel.onCaptureRequested { true }
        val before = viewModel.viewState.value
        listOf(Error("camera fatal"), AssertionError("camera invariant")).forEach { fatal ->
            assertSame(fatal, assertFailsWith<Error> { viewModel.onUIEvent(ScanUIEvent.OnCameraFailed(fatal)) })
            assertEquals(before, viewModel.viewState.value)
        }
    }

    @Test
    fun `when capture callback has fatal error then original escapes instead of error text`() {
        val fatal = AssertionError("capture invariant")
        assertSame(fatal, assertFailsWith<AssertionError> { viewModel.onCaptureRequested { throw fatal } })
        assertEquals(ScanViewState(status = ScanStatus.Capturing), viewModel.viewState.value)
    }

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
