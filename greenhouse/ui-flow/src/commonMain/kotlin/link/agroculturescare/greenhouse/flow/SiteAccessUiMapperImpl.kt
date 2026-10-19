package link.agroculturescare.greenhouse.flow

import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.core.error.rethrowIfUnrecoverable
import link.agroculturescare.greenhouse.model.SiteAccessErrorKeys

class SiteAccessUiMapperImpl : SiteAccessUiMapper {
    override fun mapError(failure: Throwable): SiteAccessUIError {
        failure.rethrowIfUnrecoverable()
        return when ((failure as? BusinessException)?.key) {
            SiteAccessErrorKeys.CODE -> SiteAccessUIError.CODE
            SiteAccessErrorKeys.RATE_LIMIT -> SiteAccessUIError.RATE_LIMIT
            ErrorKeys.CONNECTION, ErrorKeys.TIMEOUT -> SiteAccessUIError.CONNECTION
            ErrorKeys.SERVICE -> SiteAccessUIError.SERVICE
            else -> SiteAccessUIError.UNKNOWN
        }
    }
}
