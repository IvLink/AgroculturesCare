package link.agroculturescare.history.flow

import link.agroculturescare.history.model.HistoryUseCases

class HistoryDependenciesContainer(
    val useCases: HistoryUseCases,
    val mapper: HistoryUiMapper,
    val resources: HistoryResources,
    val navigator: HistoryExternalNavigator,
)
