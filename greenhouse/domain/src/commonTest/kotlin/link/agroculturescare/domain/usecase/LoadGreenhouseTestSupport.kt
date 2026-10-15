package link.agroculturescare.domain.usecase

import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.greenhouse.model.GreenhouseScenario
import link.agroculturescare.greenhouse.model.GreenhouseSnapshot
import link.agroculturescare.greenhouse.model.LoadGreenhouseParams

/** Existing day-only cases still exercise the public typed execute contract. */
internal suspend fun UseCase<LoadGreenhouseParams, GreenhouseSnapshot>.execute(scenario: GreenhouseScenario) =
    execute(LoadGreenhouseParams(scenario))
