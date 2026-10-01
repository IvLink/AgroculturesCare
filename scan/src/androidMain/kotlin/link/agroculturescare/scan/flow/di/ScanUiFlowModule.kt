package link.agroculturescare.scan.flow.di

import link.agroculturescare.scan.flow.ScanDependenciesContainer
import link.agroculturescare.scan.flow.ScanExternalNavigator
import link.agroculturescare.scan.flow.ScanViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val scanUiFlowModule = module {
    viewModel { ScanViewModel() }
    factory { (navigator: ScanExternalNavigator) -> ScanDependenciesContainer(get(), navigator) }
}
