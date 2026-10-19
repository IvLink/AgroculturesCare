package link.agroculturescare.greenhouse.flow

import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.core.error.rethrowIfUnrecoverable
import link.agroculturescare.greenhouse.model.PushErrorKeys
import link.agroculturescare.greenhouse.model.PushStatus
import link.agroculturescare.greenhouse.model.SiteAccessErrorKeys

class PushUiMapperImpl : PushUiMapper {
    override fun map(status: PushStatus) = PushUIState(status.supported, status.paired, status.enabled, status.permissionGranted, status.syncPending)
    override fun mapError(failure: Throwable): PushUIError {
        failure.rethrowIfUnrecoverable()
        return when ((failure as? BusinessException)?.key) {
        PushErrorKeys.PAIRING_CODE -> PushUIError.PAIRING_CODE
        PushErrorKeys.RATE_LIMIT -> PushUIError.RATE_LIMIT
        PushErrorKeys.INVALID_BINDING -> PushUIError.INVALID_BINDING
        SiteAccessErrorKeys.REQUIRED -> PushUIError.INVALID_BINDING
        PushErrorKeys.NOT_CONFIGURED -> PushUIError.SERVER_NOT_CONFIGURED
        PushErrorKeys.FIREBASE -> PushUIError.FIREBASE
        ErrorKeys.CONNECTION, ErrorKeys.TIMEOUT -> PushUIError.CONNECTION
        ErrorKeys.SERVICE -> PushUIError.SERVICE
        else -> PushUIError.UNKNOWN
        }
    }
}
