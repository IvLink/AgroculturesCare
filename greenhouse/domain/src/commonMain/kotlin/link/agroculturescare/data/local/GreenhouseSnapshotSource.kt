package link.agroculturescare.data.local

import link.agroculturescare.greenhouse.model.GreenhouseSnapshot

interface GreenhouseSnapshotSource {
    suspend fun load(key: String): GreenhouseSnapshot?
    suspend fun store(key: String, snapshot: GreenhouseSnapshot)
}
