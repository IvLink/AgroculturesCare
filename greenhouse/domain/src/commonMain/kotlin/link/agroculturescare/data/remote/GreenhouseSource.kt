package link.agroculturescare.data.remote

import link.agroculturescare.greenhouse.model.GreenhouseScenario
import link.agroculturescare.greenhouse.model.GreenhouseSnapshot

interface GreenhouseSource {
    suspend fun load(scenario: GreenhouseScenario): GreenhouseSnapshot
}
