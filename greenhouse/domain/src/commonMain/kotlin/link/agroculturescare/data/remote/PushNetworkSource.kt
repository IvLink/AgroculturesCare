package link.agroculturescare.data.remote

import link.agroculturescare.greenhouse.model.PushBinding

interface PushNetworkSource {
    suspend fun pair(code: String, installationId: String, fid: String): PushBinding
    suspend fun register(credential: String, fid: String)
    suspend fun disable(credential: String)
}
