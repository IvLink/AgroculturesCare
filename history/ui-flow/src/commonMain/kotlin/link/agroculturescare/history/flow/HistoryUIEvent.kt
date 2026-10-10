package link.agroculturescare.history.flow

import link.agroculturescare.history.model.ObservationPeriod
import link.agroculturescare.history.model.ObservationResult

sealed interface HistoryUIEvent {
    object OnRefresh : HistoryUIEvent
    data class OnPeriodSelected(val period: ObservationPeriod) : HistoryUIEvent
    data class OnResultSelected(val result: ObservationResult?) : HistoryUIEvent
    data class OnRecommendations(val id: String) : HistoryUIEvent
    data class OnRequestDelete(val id: String) : HistoryUIEvent
    object OnCancelDelete : HistoryUIEvent
    object OnConfirmDelete : HistoryUIEvent
}
