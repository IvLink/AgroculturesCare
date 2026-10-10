package link.agroculturescare.data.local

import link.agroculturescare.history.model.Observation
import link.agroculturescare.history.model.ObservationWindowQuery
import link.agroculturescare.history.model.SaveObservationParams

interface HistoryLocalSource {
    suspend fun load(query: ObservationWindowQuery): List<Observation>
    suspend fun save(params: SaveObservationParams): Observation
    suspend fun delete(id: String)
    suspend fun thumbnail(id: String): ByteArray?
}
