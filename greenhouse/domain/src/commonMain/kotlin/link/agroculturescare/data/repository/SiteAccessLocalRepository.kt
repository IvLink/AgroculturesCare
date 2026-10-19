package link.agroculturescare.data.repository

import link.agroculturescare.data.local.SiteAccessLocalSource
import link.agroculturescare.greenhouse.model.SiteAccessBinding

class SiteAccessLocalRepository(private val source: SiteAccessLocalSource) {
    suspend fun load() = source.load()
    suspend fun save(binding: SiteAccessBinding) = source.save(binding)
    suspend fun installationId() = source.installationId()
}
