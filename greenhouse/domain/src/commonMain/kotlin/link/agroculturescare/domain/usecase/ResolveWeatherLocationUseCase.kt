package link.agroculturescare.domain.usecase

import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.domain.CurrentWeatherLocationProvider
import link.agroculturescare.domain.DeviceLocationProvider
import link.agroculturescare.greenhouse.model.WeatherLocation
import kotlin.coroutines.CoroutineContext

class ResolveWeatherLocationUseCase(
    private val deviceProvider: DeviceLocationProvider,
    private val currentProvider: CurrentWeatherLocationProvider,
    context: CoroutineContext,
    resolver: ExceptionsResolver,
) : BaseUseCase<Boolean, WeatherLocation?>(context, resolver) {
    override suspend fun executeActual(param: Boolean): WeatherLocation? {
        currentProvider.update(null)
        return if (param) deviceProvider.current().also(currentProvider::update) else null
    }
}
