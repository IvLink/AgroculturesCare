package link.agroculturescare.data.repository

import link.agroculturescare.data.remote.GreenhouseSource
import link.agroculturescare.greenhouse.model.GreenhouseScenario
import link.agroculturescare.greenhouse.model.GreenhouseHistoryPeriod

class GreenhouseRepository(private val source: GreenhouseSource) {
    suspend fun load(scenario: GreenhouseScenario, period: GreenhouseHistoryPeriod = GreenhouseHistoryPeriod.DAY) = source.load(scenario, period)
}
