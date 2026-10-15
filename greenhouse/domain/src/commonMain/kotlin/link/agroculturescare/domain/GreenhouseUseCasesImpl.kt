package link.agroculturescare.domain

import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.domain.usecase.LoadGreenhouseUseCase
import link.agroculturescare.domain.usecase.ResolveWeatherLocationUseCase
import link.agroculturescare.greenhouse.model.WeatherLocation
import link.agroculturescare.greenhouse.model.GreenhouseScenario
import link.agroculturescare.greenhouse.model.LoadGreenhouseParams
import link.agroculturescare.greenhouse.model.GreenhouseSnapshot
import link.agroculturescare.greenhouse.model.GreenhouseUseCases
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class GreenhouseUseCasesImpl : GreenhouseUseCases, KoinComponent {
    override val load: UseCase<LoadGreenhouseParams, GreenhouseSnapshot> by inject<LoadGreenhouseUseCase>()
    override val locate: UseCase<Boolean, WeatherLocation?> by inject<ResolveWeatherLocationUseCase>()
}
