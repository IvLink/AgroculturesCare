package link.agroculturescare.domain.usecase

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.data.remote.OpenWeatherConfigProvider
import link.agroculturescare.data.repository.WeatherRepository
import link.agroculturescare.domain.GreenhouseClockProvider
import link.agroculturescare.domain.exception.WeatherServiceException
import link.agroculturescare.greenhouse.model.WeatherDataSource
import link.agroculturescare.greenhouse.model.WeatherFailure
import link.agroculturescare.greenhouse.model.WeatherOverview
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.minutes

class LoadWeatherUseCase(
    private val repository: WeatherRepository,
    private val clockProvider: GreenhouseClockProvider,
    private val configProvider: OpenWeatherConfigProvider,
    context: CoroutineContext,
    resolver: ExceptionsResolver,
) : BaseUseCase<Unit, WeatherOverview>(context, resolver) {
    private val mutex = Mutex()
    private var cached: WeatherOverview? = null

    override suspend fun executeActual(param: Unit): WeatherOverview = mutex.withLock {
        val location = configProvider.get().location ?: throw WeatherServiceException(WeatherFailure.NOT_CONFIGURED)
        val now = clockProvider.now()
        cached?.takeIf { it.location == location && now - it.fetchedAt in 0.minutes..<30.minutes }?.let { return@withLock it }
        coroutineScope {
            val current = async { repository.current() }
            val forecast = async { repository.forecast() }
            val conditions = current.await()
            WeatherOverview(
                observedAt = conditions.observedAt,
                temperatureC = conditions.temperatureC,
                humidityPct = conditions.humidityPct,
                forecast = forecast.await(),
                source = WeatherDataSource.OPENWEATHER,
                location = location,
                apiLocationName = conditions.apiLocationName,
                fetchedAt = clockProvider.now(),
            ).also { cached = it }
        }
    }
}
