package link.agroculturescare.greenhouse.model

import link.agroculturescare.core.usecase.UseCase

interface GreenhouseUseCases {
    val load: UseCase<LoadGreenhouseParams, GreenhouseSnapshot>
    val locate: UseCase<Boolean, WeatherLocation?>
}
