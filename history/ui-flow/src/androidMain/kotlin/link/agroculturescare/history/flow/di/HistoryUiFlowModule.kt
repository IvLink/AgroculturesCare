package link.agroculturescare.history.flow.di

import link.agroculturescare.history.flow.*
import org.koin.core.module.dsl.factoryOf
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.bind
import org.koin.dsl.module

val historyUiFlowModule = module {
    factory<HistoryUiMapper> { HistoryUiMapperImpl() }
    factoryOf(::HistoryResources)
    factory { (navigator: HistoryExternalNavigator) -> HistoryDependenciesContainer(get(), get(), get(), navigator) }
    viewModel { (container: HistoryDependenciesContainer) ->
        HistoryViewModel(container.useCases, container.mapper, container.navigator, get())
    }
}
