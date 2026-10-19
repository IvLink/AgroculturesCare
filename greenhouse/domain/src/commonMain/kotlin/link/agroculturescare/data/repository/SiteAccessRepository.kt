package link.agroculturescare.data.repository

import link.agroculturescare.data.remote.SiteAccessNetworkSource

class SiteAccessRepository(private val source: SiteAccessNetworkSource) {
    suspend fun pair(code: String, installationId: String) = source.pair(code, installationId)
}
