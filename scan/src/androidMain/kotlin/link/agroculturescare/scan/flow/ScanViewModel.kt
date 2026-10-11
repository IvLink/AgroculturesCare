package link.agroculturescare.scan.flow

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import link.agroculturescare.scan.domain.LeafDetectionResult
import link.agroculturescare.error.UIError
import link.agroculturescare.error.toUIError
import link.agroculturescare.error.asBlockingUIError

/** Авто-RAG отключён: пилотный кандидат требует подтверждения; opt-in — для тестов цепочки. */
class ScanViewModel(private val automaticDiagnosisEnabled: Boolean = false) : ViewModel() {
    private val lock = Any()
    private val _viewState = MutableStateFlow(ScanViewState())
    val viewState = _viewState.asStateFlow()

    private val effectsChannel = Channel<ScanEffect>(Channel.BUFFERED)
    val effects = effectsChannel.receiveAsFlow()

    /** Вызывается кнопкой: arm анализатора ровно один раз, пока попытка не завершилась. */
    fun onCaptureRequested(requestCapture: () -> Boolean) = synchronized(lock) {
        val current = _viewState.value
        if (current.status == ScanStatus.Capturing || current.status == ScanStatus.Diagnosing ||
            current.errorMessage != null
        ) return@synchronized
        _viewState.value = current.copy(status = ScanStatus.Capturing, candidate = null, uiError = null,
            savedObservationId = null, historySaveFailed = false)
        try {
            if (!requestCapture()) {
                _viewState.value = current.copy(uiError = UIError.Warning("Камера не готова. Попробуйте ещё раз."))
            }
        } catch (error: Exception) {
            _viewState.value = current.copy(uiError = error.toUIError())
        }
    }

    fun onUIEvent(event: ScanUIEvent) = synchronized(lock) {
        when (event) {
            is ScanUIEvent.OnFrameAnalyzed -> onFrameAnalyzed(event.result)
            is ScanUIEvent.OnAnalysisFailed -> onFailure(event.error.toUIError())
            is ScanUIEvent.OnCameraFailed -> onFailure(event.error.asBlockingUIError())
            is ScanUIEvent.OnObservationSaved -> {
                if (_viewState.value.status in listOf(ScanStatus.Candidate, ScanStatus.Healthy, ScanStatus.Uncertain, ScanStatus.InputRejected)) {
                    _viewState.value = _viewState.value.copy(savedObservationId = event.id, historySaveFailed = false)
                }
            }
            ScanUIEvent.OnObservationSaveFailed -> {
                if (_viewState.value.status in listOf(ScanStatus.Candidate, ScanStatus.Healthy, ScanStatus.Uncertain, ScanStatus.InputRejected)) {
                    _viewState.value = _viewState.value.copy(historySaveFailed = true, savedObservationId = null)
                }
            }
            ScanUIEvent.OnConfirmCandidate -> onConfirmCandidate()
            ScanUIEvent.OnRetryCamera -> {
                _viewState.value = ScanViewState(cameraRetryKey = _viewState.value.cameraRetryKey + 1)
            }
            ScanUIEvent.OnStopScanning -> {
                if (_viewState.value.status != ScanStatus.Diagnosing) {
                    _viewState.value = ScanViewState(cameraRetryKey = _viewState.value.cameraRetryKey)
                }
            }
            ScanUIEvent.OnResetScan -> _viewState.value = ScanViewState(
                cameraRetryKey = _viewState.value.cameraRetryKey
            )
        }
    }

    private fun onFrameAnalyzed(result: LeafDetectionResult) {
        if (_viewState.value.status != ScanStatus.Capturing) return
        when (result) {
            is LeafDetectionResult.InputRejected -> showResult(ScanStatus.InputRejected)
            is LeafDetectionResult.Healthy -> showResult(ScanStatus.Healthy)
            is LeafDetectionResult.Uncertain -> showResult(ScanStatus.Uncertain)
            LeafDetectionResult.ModelUnavailable -> showResult(ScanStatus.ModelUnavailable)
            is LeafDetectionResult.Disease -> {
                if (automaticDiagnosisEnabled) {
                    _viewState.value = _viewState.value.copy(status = ScanStatus.Diagnosing)
                    effectsChannel.trySend(ScanEffect.DiagnoseDisease(result.detection.name))
                } else {
                    _viewState.value = _viewState.value.copy(
                        status = ScanStatus.Candidate,
                        candidate = result.detection,
                        uiError = null
                    )
                }
            }
        }
    }

    private fun onConfirmCandidate() {
        val current = _viewState.value
        if (current.status != ScanStatus.Candidate) return
        val candidate = current.candidate ?: return
        _viewState.value = current.copy(status = ScanStatus.Diagnosing, candidate = null)
        effectsChannel.trySend(ScanEffect.DiagnoseDisease(candidate.name))
    }

    private fun showResult(status: ScanStatus) {
        _viewState.value = _viewState.value.copy(status = status, candidate = null, uiError = null)
    }

    private fun onFailure(error: UIError) {
        if (_viewState.value.status == ScanStatus.Diagnosing) return
        _viewState.value = _viewState.value.copy(
            status = ScanStatus.Idle,
            candidate = null,
            uiError = error
        )
    }
}
