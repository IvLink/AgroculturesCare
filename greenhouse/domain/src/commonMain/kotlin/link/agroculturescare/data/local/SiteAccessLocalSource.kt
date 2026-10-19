package link.agroculturescare.data.local

import link.agroculturescare.greenhouse.model.SiteAccessBinding

interface SiteAccessLocalSource {
    suspend fun load(): SiteAccessBinding?
    suspend fun save(binding: SiteAccessBinding)
    suspend fun installationId(): String
    suspend fun invalidate(credential: String)
}
