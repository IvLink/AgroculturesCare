package link.agroculturescare.data.remote

import link.agroculturescare.greenhouse.model.GreenhouseScenario
import link.agroculturescare.greenhouse.model.GreenhouseSnapshot
import link.agroculturescare.greenhouse.model.GreenhouseHistoryPeriod

interface GreenhouseSource {
    suspend fun load(scenario: GreenhouseScenario, period: GreenhouseHistoryPeriod = GreenhouseHistoryPeriod.DAY): GreenhouseSnapshot
}
