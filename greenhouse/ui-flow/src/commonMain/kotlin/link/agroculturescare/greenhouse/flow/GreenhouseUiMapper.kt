package link.agroculturescare.greenhouse.flow

import link.agroculturescare.greenhouse.model.GreenhouseSnapshot

interface GreenhouseUiMapper {
    fun map(snapshot: GreenhouseSnapshot): GreenhouseDashboardUiModel
    fun mapError(failure: Throwable): GreenhouseUIError
}
