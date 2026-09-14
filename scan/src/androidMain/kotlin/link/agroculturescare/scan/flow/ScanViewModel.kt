package link.agroculturescare.scan.flow

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import link.agroculturescare.scan.domain.DetectionStabilizer

class ScanViewModel(
    private val stabilizer: DetectionStabilizer = DetectionStabilizer()
) : ViewModel() {
    private val _viewState = MutableStateFlow(ScanViewState())
    val viewState: StateFlow<ScanViewState> = _viewState.asStateFlow()

    private val effectsChannel = Channel<ScanEffect>(Channel.BUFFERED)
    val effects = effectsChannel.receiveAsFlow()

    fun onUIEvent(event: ScanUIEvent) = synchronized(stabilizer) {
        when (event) {
            is ScanUIEvent.OnFrameAnalyzed -> onFrameAnalyzed(event)
            is ScanUIEvent.OnAnalysisFailed -> onAnalysisFailed(event)
            ScanUIEvent.OnConfirmDetection -> onConfirmDetection()
            ScanUIEvent.OnDismissDetection -> resetDetection()
            ScanUIEvent.OnDismissError -> _viewState.update { it.copy(errorMessage = null) }
        }
    }

    private fun onFrameAnalyzed(event: ScanUIEvent.OnFrameAnalyzed) {
        val candidate = stabilizer.accept(event.detection)
        _viewState.update { it.copy(candidate = candidate, errorMessage = null) }
    }

    private fun onAnalysisFailed(event: ScanUIEvent.OnAnalysisFailed) {
        stabilizer.reset()
        _viewState.value = ScanViewState(errorMessage = event.error.displayMessage())
    }

    private fun onConfirmDetection() {
        val candidate = _viewState.value.candidate ?: return
        resetDetection()
        effectsChannel.trySend(ScanEffect.DiagnoseDisease(candidate.name))
    }

    private fun resetDetection() {
        stabilizer.reset()
        _viewState.value = ScanViewState()
    }
}

private fun Throwable.displayMessage(): String =
    message?.takeIf { it.isNotBlank() } ?: this::class.simpleName.orEmpty()
