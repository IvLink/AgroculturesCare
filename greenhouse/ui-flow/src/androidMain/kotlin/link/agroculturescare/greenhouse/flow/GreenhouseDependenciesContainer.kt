package link.agroculturescare.greenhouse.flow

import link.agroculturescare.greenhouse.model.GreenhouseUseCases

class GreenhouseDependenciesContainer(
    val useCases: GreenhouseUseCases,
    val uiMapper: GreenhouseUiMapper,
    val resources: GreenhouseResources,
)
