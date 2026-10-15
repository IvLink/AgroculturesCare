package link.agroculturescare.data.local

import link.agroculturescare.greenhouse.model.PushBinding

interface PushLocalSource {
    suspend fun load(): PushBinding?
    suspend fun save(binding: PushBinding)
    suspend fun installationId(): String
    suspend fun compareAndSet(expected: PushBinding, replacement: PushBinding?): Boolean
}
