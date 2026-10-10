package link.agroculturescare.data.repository

import link.agroculturescare.data.remote.GreenhouseSource
import link.agroculturescare.greenhouse.model.GreenhouseScenario

class GreenhouseRepository(private val source: GreenhouseSource) {
    suspend fun load(scenario: GreenhouseScenario) = source.load(scenario)
}
