package link.agroculturescare.greenhouse.flow.di

import link.agroculturescare.greenhouse.flow.GreenhouseDependenciesContainer
import link.agroculturescare.greenhouse.flow.GreenhouseResources
import link.agroculturescare.greenhouse.flow.GreenhouseUiMapper
import link.agroculturescare.greenhouse.flow.GreenhouseUiMapperImpl
import link.agroculturescare.greenhouse.flow.GreenhouseViewModel
import link.agroculturescare.greenhouse.model.MeasurementOrigin
import link.agroculturescare.greenhouse.model.SiteApiConfig
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val greenhouseUiFlowModule = module {
    viewModel { (container: GreenhouseDependenciesContainer) ->
        GreenhouseViewModel(container.useCases, container.uiMapper, get(), container.measurementOrigin)
    }
    factory<GreenhouseUiMapper> { GreenhouseUiMapperImpl() }
    factory { GreenhouseResources() }
    factory { GreenhouseDependenciesContainer(get(), get(), get(),
        if (getOrNull<SiteApiConfig>()?.isConfigured == true) MeasurementOrigin.SIMULATOR else MeasurementOrigin.DEMO) }
}
