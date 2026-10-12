package link.agroculturescare.greenhouse.flow

import link.agroculturescare.greenhouse.model.GreenhouseUseCases
import link.agroculturescare.greenhouse.model.MeasurementOrigin

class GreenhouseDependenciesContainer(
    val useCases: GreenhouseUseCases,
    val uiMapper: GreenhouseUiMapper,
    val resources: GreenhouseResources,
    val measurementOrigin: MeasurementOrigin = MeasurementOrigin.DEMO,
)
