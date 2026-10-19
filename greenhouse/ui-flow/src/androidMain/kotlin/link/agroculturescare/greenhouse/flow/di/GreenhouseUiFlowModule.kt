package link.agroculturescare.greenhouse.flow.di

import link.agroculturescare.greenhouse.flow.GreenhouseDependenciesContainer
import link.agroculturescare.greenhouse.flow.GreenhouseResources
import link.agroculturescare.greenhouse.flow.GreenhouseUiMapper
import link.agroculturescare.greenhouse.flow.GreenhouseUiMapperImpl
import link.agroculturescare.greenhouse.flow.GreenhouseViewModel
import link.agroculturescare.greenhouse.model.MeasurementOrigin
import link.agroculturescare.greenhouse.model.SiteApiConfig
import link.agroculturescare.greenhouse.model.GreenhousePushUseCases
import link.agroculturescare.greenhouse.flow.PushUiMapper
import link.agroculturescare.greenhouse.flow.PushUiMapperImpl
import link.agroculturescare.greenhouse.flow.SiteAccessUiMapper
import link.agroculturescare.greenhouse.flow.SiteAccessUiMapperImpl
import link.agroculturescare.greenhouse.model.SiteAccessUseCases
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val greenhouseUiFlowModule = module {
    viewModel { (container: GreenhouseDependenciesContainer) ->
        GreenhouseViewModel(container.useCases, container.uiMapper, get(), container.measurementOrigin, container.pushUseCases,
            container.pushUiMapper, container.accessUseCases, container.accessUiMapper)
    }
    factory<GreenhouseUiMapper> { GreenhouseUiMapperImpl() }
    factory { GreenhouseResources() }
    factory<PushUiMapper> { PushUiMapperImpl() }
    factory<SiteAccessUiMapper> { SiteAccessUiMapperImpl() }
    factory { GreenhouseDependenciesContainer(get(), get(), get(),
        if (getOrNull<SiteApiConfig>()?.isConfigured == true) MeasurementOrigin.SIMULATOR else MeasurementOrigin.DEMO,
        getOrNull<GreenhousePushUseCases>(), get(),
        if (getOrNull<SiteApiConfig>()?.isConfigured == true) getOrNull<SiteAccessUseCases>() else null, get()) }
}
