package link.agroculturescare.history.flow

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import link.agroculturescare.history.model.*
import kotlin.coroutines.coroutineContext
import link.agroculturescare.core.error.rethrowIfUnrecoverable

class HistoryViewModel(
    private val useCases: HistoryUseCases,
    private val mapper: HistoryUiMapper,
    private val navigator: HistoryExternalNavigator,
    private val saved: SavedStateHandle,
) : ViewModel() {
    val state = MutableStateFlow(HistoryViewState(
        period = ObservationPeriod.entries.firstOrNull { it.name == saved.get<String>(PERIOD) } ?: ObservationPeriod.ALL,
        result = ObservationResult.entries.firstOrNull { it.name == saved.get<String>(RESULT) },
    ))
    private var loadJob: Job? = null
    private var observations = emptyMap<String, Observation>()

    init { onRefresh() }

    fun onUIEvent(event: HistoryUIEvent) {
        when (event) {
            HistoryUIEvent.OnRefresh -> onRefresh()
            is HistoryUIEvent.OnPeriodSelected -> {
                if (state.value.period == event.period) return
                saved[PERIOD] = event.period.name
                state.update { it.copy(period = event.period, observations = mapper.map(emptyList()), hasLoaded = false) }
                refresh()
            }
            is HistoryUIEvent.OnResultSelected -> {
                if (state.value.result == event.result) return
                saved[RESULT] = event.result?.name
                state.update { it.copy(result = event.result, observations = mapper.map(emptyList()), hasLoaded = false) }
                refresh()
            }
            is HistoryUIEvent.OnRecommendations -> {
                if (state.value.isLoading || state.value.deletingId != null || state.value.observations.none { it.id == event.id }) return
                val observation = observations[event.id] ?: return
                if (observation.result == ObservationResult.DISEASE_CANDIDATE && state.value.deletingId != event.id) {
                    observation.diseaseName?.let(navigator::diagnose)
                }
            }
            is HistoryUIEvent.OnRequestDelete -> {
                if (state.value.deletingId != null) return
                state.update { it.copy(deleteConfirmation = it.observations.firstOrNull { item -> item.id == event.id }) }
            }
            HistoryUIEvent.OnCancelDelete -> state.update { it.copy(deleteConfirmation = null) }
            HistoryUIEvent.OnConfirmDelete -> onDeleteConfirmed()
        }
    }

    fun onRefresh() {
        if (!state.value.isLoading) refresh()
    }

    private fun refresh() {
        loadJob?.cancel()
        val query = ObservationQuery(state.value.period, state.value.result)
        state.update { it.copy(isLoading = true, uiError = null, blockingError = null, deleteConfirmation = null) }
        loadJob = viewModelScope.launch {
            try {
                val loader = withContext(Dispatchers.Default) { useCases.load }
                val result = loader.execute(query)
                coroutineContext.ensureActive()
                result.onSuccess { records ->
                    observations = records.associateBy { it.id }
                    state.update { it.copy(isLoading = false, observations = mapper.map(records), hasLoaded = true) }
                }.onFailure { failure -> state.update { it.withLoadFailure(failure) } }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                coroutineContext.ensureActive()
                state.update { it.withLoadFailure(failure) }
            }
        }
    }

    private fun onDeleteConfirmed() {
        val id = state.value.deleteConfirmation?.id ?: return
        if (state.value.deletingId != null) return
        state.update { it.copy(deleteConfirmation = null, deletingId = id, uiError = null) }
        viewModelScope.launch {
            try {
                val deletion = withContext(Dispatchers.Default) { useCases.delete }
                val result = deletion.execute(id)
                coroutineContext.ensureActive()
                state.update { it.copy(deletingId = null) }
                result.onSuccess {
                    observations = observations - id
                    refresh()
                }.onFailure { failure ->
                    failure.rethrowIfUnrecoverable()
                    state.update { it.copy(uiError = HistoryUIError.DELETE_FAILED) }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                coroutineContext.ensureActive()
                state.update { it.copy(deletingId = null, uiError = HistoryUIError.DELETE_FAILED) }
            }
        }
    }

    private companion object {
        const val PERIOD = "history.period"
        const val RESULT = "history.result"
    }
}
