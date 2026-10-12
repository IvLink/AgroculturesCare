package link.agroculturescare.mapper

import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.greenhouse.model.TelemetryFailure

class TelemetryFailureMapperImpl : TelemetryFailureMapper {
    override fun map(failure: Throwable) = when ((failure as? BusinessException)?.key) {
        ErrorKeys.CONNECTION -> TelemetryFailure.CONNECTION
        ErrorKeys.TIMEOUT -> TelemetryFailure.TIMEOUT
        ErrorKeys.SERVICE, ErrorKeys.REQUEST_REJECTED -> TelemetryFailure.SERVICE
        ErrorKeys.INVALID_RESPONSE -> TelemetryFailure.INVALID_RESPONSE
        else -> TelemetryFailure.UNKNOWN
    }
}
