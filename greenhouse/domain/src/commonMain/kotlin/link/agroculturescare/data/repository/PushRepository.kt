package link.agroculturescare.data.repository

import link.agroculturescare.data.remote.PushNetworkSource

class PushRepository(private val source: PushNetworkSource) {
    suspend fun pair(code: String, installationId: String, fid: String) = source.pair(code, installationId, fid)
    suspend fun register(credential: String, fid: String) = source.register(credential, fid)
    suspend fun disable(credential: String) = source.disable(credential)
}
