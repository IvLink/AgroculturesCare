package link.agroculturescare.data.repository

import link.agroculturescare.data.local.HistoryLocalSource
import link.agroculturescare.history.model.ObservationWindowQuery
import link.agroculturescare.history.model.SaveObservationParams

class HistoryRepository(private val source: HistoryLocalSource) {
    suspend fun load(query: ObservationWindowQuery) = source.load(query)
    suspend fun save(params: SaveObservationParams) = source.save(params)
    suspend fun delete(id: String) = source.delete(id)
    suspend fun thumbnail(id: String) = source.thumbnail(id)
}
