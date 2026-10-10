package link.agroculturescare.history.flow

import kotlinx.collections.immutable.ImmutableList
import link.agroculturescare.history.model.Observation

interface HistoryUiMapper { fun map(observations: List<Observation>): ImmutableList<HistoryObservationUiModel> }
