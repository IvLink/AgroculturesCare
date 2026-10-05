package link.agroculturescare.monitor.ui.di

import link.agroculturescare.monitor.domain.MonitorApi
import link.agroculturescare.monitor.ui.MonitorDependenciesContainer
import link.agroculturescare.monitor.ui.MonitorExternalNavigator
import link.agroculturescare.monitor.ui.MonitorViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val monitorUiFlowModule = module {
    viewModel { MonitorViewModel(api = get<MonitorApi>()) }
    factory { (navigator: MonitorExternalNavigator) -> MonitorDependenciesContainer(get(), navigator) }
}
