package link.agroculturescare.greenhouse.flow

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import link.agroculturescare.core.error.rethrowIfUnrecoverable
import link.agroculturescare.greenhouse.model.SiteAccessUseCases

fun GreenhouseAccessDelegate(state: MutableStateFlow<GreenhouseViewState>, scope: CoroutineScope,
    useCases: SiteAccessUseCases?, mapper: SiteAccessUiMapper, onAuthorized: () -> Unit) = object : GreenhouseAccessDelegate {
    private var statusJob: Job? = null
    override fun onStatusRefresh() {
        if (useCases == null || state.value.isAccessBusy) return
        statusJob?.cancel()
        statusJob = scope.launch {
            try {
                useCases.status.execute(Unit)
                    .onSuccess { authorized -> state.update { it.copy(siteAuthorized = authorized) } }
                    .onFailure { failure -> state.update { it.copy(accessError = mapper.mapError(failure)) } }
            } catch (failure: Exception) {
                failure.rethrowIfUnrecoverable()
                state.update { it.copy(accessError = mapper.mapError(failure)) }
            }
        }
    }
    override fun onCodeChanged(code: String) {
        if (!state.value.isAccessBusy) state.update { it.copy(accessCode = code.uppercase()
            .filter { char -> char in 'A'..'Z' || char in '2'..'7' }.take(8), accessError = null) }
    }
    override fun onPair() {
        if (useCases == null || state.value.isAccessBusy || state.value.siteAuthorized) return
        statusJob?.cancel()
        val code = state.value.accessCode
        state.update { it.copy(isAccessBusy = true, accessError = null, accessCode = "") }
        scope.launch {
            try {
                useCases.pair.execute(code).onSuccess {
                    state.update { it.copy(siteAuthorized = true) }
                    onAuthorized()
                }.onFailure { failure -> state.update { it.copy(accessError = mapper.mapError(failure)) } }
            } catch (failure: Exception) {
                failure.rethrowIfUnrecoverable()
                state.update { it.copy(accessError = mapper.mapError(failure)) }
            } finally { state.update { it.copy(isAccessBusy = false) } }
        }
    }
}
