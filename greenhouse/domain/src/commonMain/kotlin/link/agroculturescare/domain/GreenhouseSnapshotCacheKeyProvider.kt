package link.agroculturescare.domain

import link.agroculturescare.greenhouse.model.GreenhouseScenario

fun interface GreenhouseSnapshotCacheKeyProvider {
    fun key(scenario: GreenhouseScenario): String?
}
