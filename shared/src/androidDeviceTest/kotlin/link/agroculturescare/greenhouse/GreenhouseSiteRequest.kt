package link.agroculturescare.greenhouse

import kotlinx.coroutines.CompletableDeferred
import link.agroculturescare.greenhouse.model.GreenhouseScenario
import link.agroculturescare.greenhouse.model.GreenhouseSnapshot

internal class GreenhouseSiteRequest(val scenario: GreenhouseScenario) {
    val reply = CompletableDeferred<Result<GreenhouseSnapshot>>()
}
