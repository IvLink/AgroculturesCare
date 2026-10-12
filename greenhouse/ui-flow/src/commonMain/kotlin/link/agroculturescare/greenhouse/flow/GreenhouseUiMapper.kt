package link.agroculturescare.greenhouse.flow

import link.agroculturescare.greenhouse.model.GreenhouseSnapshot
import link.agroculturescare.greenhouse.model.TelemetryFailure

interface GreenhouseUiMapper {
    fun map(snapshot: GreenhouseSnapshot): GreenhouseDashboardUiModel
    fun mapError(failure: Throwable): GreenhouseUIError
    fun mapTelemetryError(failure: TelemetryFailure): GreenhouseUIError
}
