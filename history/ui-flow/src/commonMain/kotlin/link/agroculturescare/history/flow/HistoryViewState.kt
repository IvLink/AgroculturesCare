package link.agroculturescare.history.flow

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import link.agroculturescare.history.model.ObservationPeriod
import link.agroculturescare.history.model.ObservationResult

@Immutable
data class HistoryViewState(
    val isLoading: Boolean = false,
    val observations: ImmutableList<HistoryObservationUiModel> = persistentListOf(),
    val period: ObservationPeriod = ObservationPeriod.ALL,
    val result: ObservationResult? = null,
    val uiError: HistoryUIError? = null,
    val blockingError: HistoryUIError? = null,
    val hasLoaded: Boolean = false,
    val deletingId: String? = null,
    val deleteConfirmation: HistoryObservationUiModel? = null,
)
