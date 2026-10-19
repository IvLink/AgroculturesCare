package link.agroculturescare.domain

import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.data.local.SiteAccessLocalSource
import link.agroculturescare.greenhouse.model.SiteAccessErrorKeys

class SiteAccessCredentialProviderImpl(private val source: SiteAccessLocalSource) : SiteAccessCredentialProvider {
    override suspend fun credential() = source.load()?.credential
        ?: throw BusinessException.WarningException(null, key = SiteAccessErrorKeys.REQUIRED)
    override suspend fun rejected(credential: String) = source.invalidate(credential)
}
