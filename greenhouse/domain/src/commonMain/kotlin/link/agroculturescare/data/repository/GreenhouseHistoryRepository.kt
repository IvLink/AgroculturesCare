package link.agroculturescare.data.repository

import link.agroculturescare.data.local.GreenhouseHistorySource
import link.agroculturescare.greenhouse.model.StoreSensorHistoryParams

class GreenhouseHistoryRepository(private val source: GreenhouseHistorySource) {
    suspend fun storeAndRead(params: StoreSensorHistoryParams) = source.storeAndRead(params)
}
