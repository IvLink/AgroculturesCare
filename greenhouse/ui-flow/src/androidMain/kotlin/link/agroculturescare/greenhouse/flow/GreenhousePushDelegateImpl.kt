package link.agroculturescare.greenhouse.flow

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import link.agroculturescare.core.error.rethrowIfUnrecoverable
import link.agroculturescare.greenhouse.model.GreenhousePushUseCases

fun GreenhousePushDelegate(state: MutableStateFlow<GreenhouseViewState>, scope: CoroutineScope,
    useCases: GreenhousePushUseCases?, mapper: PushUiMapper) = object : GreenhousePushDelegate {
    private var statusJob: Job? = null
    private fun mutate(enable: Boolean) {
        if (useCases == null) return
        statusJob?.cancel()
        scope.launch {
            try {
                val result = if (enable) useCases.enable.execute(state.value.pairingCode) else useCases.disable.execute(Unit)
                result.onSuccess { next -> state.update { it.copy(pushStatus = mapper.map(next), pairingCode = "", pushError = null) } }
                    .onFailure { failure ->
                        val next = useCases.status.execute(Unit).getOrNull()
                        state.update { it.copy(pushStatus = next?.let(mapper::map) ?: it.pushStatus, pushError = mapper.mapError(failure)) }
                    }
            } catch (failure: Exception) {
                failure.rethrowIfUnrecoverable()
                state.update { it.copy(pushError = mapper.mapError(failure)) }
            } finally { state.update { it.copy(isPushBusy = false) } }
        }
    }
    override fun onStatusRefresh() {
        if (useCases == null || state.value.isPushBusy) return
        statusJob?.cancel()
        statusJob = scope.launch {
            try {
                useCases.status.execute(Unit).onSuccess { next -> state.update {
                    val completedOptOut = it.pushStatus?.syncPending == true && !next.syncPending && !next.enabled
                    it.copy(pushStatus = mapper.map(next), pushError = if (completedOptOut) null else it.pushError)
                } }
                    .onFailure { failure -> state.update { it.copy(pushError = mapper.mapError(failure)) } }
            } catch (failure: Exception) { failure.rethrowIfUnrecoverable(); state.update { it.copy(pushError = mapper.mapError(failure)) } }
        }
    }
    override fun onCodeChanged(code: String) {
        if (!state.value.isPushBusy) state.update { it.copy(pairingCode = code.uppercase().filter { char -> char in 'A'..'Z' || char in '2'..'7' }.take(8), pushError = null) }
    }
    override fun onBeginPermissionRequest(): Boolean {
        if (useCases == null || state.value.isPushBusy) return false
        statusJob?.cancel()
        state.update { it.copy(isPushBusy = true, pushAwaitingPermission = true, pushError = null) }
        return true
    }
    override fun onPermissionResult(granted: Boolean) {
        if (!state.value.pushAwaitingPermission) { onStatusRefresh(); return }
        state.update { it.copy(pushAwaitingPermission = false) }
        if (granted) mutate(enable = true)
        else state.update { it.copy(isPushBusy = false, pushError = PushUIError.PERMISSION) }
    }
    override fun onDisable() {
        if (useCases == null || state.value.isPushBusy) return
        state.update { it.copy(isPushBusy = true, pushError = null) }
        mutate(enable = false)
    }
}
