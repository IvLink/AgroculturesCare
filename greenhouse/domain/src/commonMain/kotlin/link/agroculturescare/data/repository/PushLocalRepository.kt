package link.agroculturescare.data.repository

import link.agroculturescare.data.local.PushLocalSource
import link.agroculturescare.greenhouse.model.PushBinding

class PushLocalRepository(private val source: PushLocalSource) {
    suspend fun load() = source.load()
    suspend fun save(binding: PushBinding) = source.save(binding)
    suspend fun installationId() = source.installationId()
    suspend fun compareAndSet(expected: PushBinding, replacement: PushBinding?) = source.compareAndSet(expected, replacement)
}
