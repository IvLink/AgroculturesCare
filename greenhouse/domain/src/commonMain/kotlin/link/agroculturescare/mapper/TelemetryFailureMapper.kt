package link.agroculturescare.mapper

import link.agroculturescare.greenhouse.model.TelemetryFailure

interface TelemetryFailureMapper {
    fun map(failure: Throwable): TelemetryFailure
}
