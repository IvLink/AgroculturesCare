package link.agroculturescare.data.repository

import link.agroculturescare.data.local.GreenhouseSnapshotSource
import link.agroculturescare.greenhouse.model.GreenhouseSnapshot

class GreenhouseSnapshotRepository(private val source: GreenhouseSnapshotSource) {
    suspend fun load(key: String) = source.load(key)
    suspend fun store(key: String, snapshot: GreenhouseSnapshot) = source.store(key, snapshot)
}
