package link.agroculturescare.data.remote

import link.agroculturescare.greenhouse.model.SiteAccessBinding

interface SiteAccessNetworkSource {
    suspend fun pair(code: String, installationId: String): SiteAccessBinding
}
