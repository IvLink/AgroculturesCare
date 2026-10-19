package link.agroculturescare.greenhouse.flow

import link.agroculturescare.greenhouse.model.GreenhouseUseCases
import link.agroculturescare.greenhouse.model.MeasurementOrigin
import link.agroculturescare.greenhouse.model.GreenhousePushUseCases
import link.agroculturescare.greenhouse.model.SiteAccessUseCases

class GreenhouseDependenciesContainer(
    val useCases: GreenhouseUseCases,
    val uiMapper: GreenhouseUiMapper,
    val resources: GreenhouseResources,
    val measurementOrigin: MeasurementOrigin = MeasurementOrigin.DEMO,
    val pushUseCases: GreenhousePushUseCases? = null,
    val pushUiMapper: PushUiMapper = PushUiMapperImpl(),
    val accessUseCases: SiteAccessUseCases? = null,
    val accessUiMapper: SiteAccessUiMapper = SiteAccessUiMapperImpl(),
)
