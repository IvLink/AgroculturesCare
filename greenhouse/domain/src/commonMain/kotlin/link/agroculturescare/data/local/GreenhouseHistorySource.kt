package link.agroculturescare.data.local

import link.agroculturescare.greenhouse.model.GreenhouseSample
import link.agroculturescare.greenhouse.model.StoreSensorHistoryParams

fun interface GreenhouseHistorySource {
    suspend fun storeAndRead(params: StoreSensorHistoryParams): List<GreenhouseSample>
}
