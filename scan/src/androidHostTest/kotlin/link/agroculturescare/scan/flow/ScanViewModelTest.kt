package link.agroculturescare.scan.flow

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.assertEquals
import kotlin.test.assertNull
import link.agroculturescare.scan.domain.DetectedDisease
import link.agroculturescare.scan.domain.DetectionStabilizer
import org.junit.Test

internal class ScanViewModelTest {
    @Test
    fun exposesCandidateOnlyAfterThreeMatchingFrames() {
        val viewModel = ScanViewModel(DetectionStabilizer(requiredMatches = 3))
        val detection = DetectedDisease("Фитофтороз", 0.95f)

        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(detection))
        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(detection))
        assertNull(viewModel.viewState.value.candidate)

        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(detection))
        assertEquals(detection, viewModel.viewState.value.candidate)
    }

    @Test
    fun resetsSequenceAfterMismatchAndEmptyResult() {
        val viewModel = ScanViewModel(DetectionStabilizer(requiredMatches = 2))
        val bacterial = DetectedDisease("Бактериальная пятнистость", 0.95f)
        val lateBlight = DetectedDisease("Фитофтороз", 0.96f)

        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(bacterial))
        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(lateBlight))
        assertNull(viewModel.viewState.value.candidate)
        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(null))
        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(lateBlight))

        assertNull(viewModel.viewState.value.candidate)
    }

    @Test
    fun confirmationClearsStateAndEmitsDiagnosisEffect() = runBlocking {
        val viewModel = ScanViewModel(DetectionStabilizer(requiredMatches = 1))
        val detection = DetectedDisease("Фитофтороз", 0.96f)
        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(detection))
        val effect = async(start = CoroutineStart.UNDISPATCHED) { viewModel.effects.first() }

        viewModel.onUIEvent(ScanUIEvent.OnConfirmDetection)

        assertEquals(ScanEffect.DiagnoseDisease(detection.name), effect.await())
        assertEquals(ScanViewState(), viewModel.viewState.value)
    }

    @Test
    fun effectEmittedBeforeCollectionRemainsBuffered() = runBlocking {
        val viewModel = ScanViewModel(DetectionStabilizer(requiredMatches = 1))
        val detection = DetectedDisease("Фитофтороз", 0.96f)
        viewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(detection))

        viewModel.onUIEvent(ScanUIEvent.OnConfirmDetection)

        assertEquals(ScanEffect.DiagnoseDisease(detection.name), viewModel.effects.first())
    }

    @Test
    fun analysisFailureClearsCandidateAndExposesMessage() {
        val viewModel = ScanViewModel(DetectionStabilizer(requiredMatches = 1))
        viewModel.onUIEvent(
            ScanUIEvent.OnFrameAnalyzed(DetectedDisease("Фитофтороз", 0.96f))
        )

        viewModel.onUIEvent(ScanUIEvent.OnAnalysisFailed(IllegalStateException("camera failed")))

        assertNull(viewModel.viewState.value.candidate)
        assertEquals("camera failed", viewModel.viewState.value.errorMessage)
    }

    @Test
    fun dismissErrorClearsOnlyTheError() {
        val viewModel = ScanViewModel()
        viewModel.onUIEvent(ScanUIEvent.OnAnalysisFailed(IllegalStateException("camera failed")))

        viewModel.onUIEvent(ScanUIEvent.OnDismissError)

        assertEquals(null, viewModel.viewState.value.errorMessage)
    }
}
