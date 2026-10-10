package link.agroculturescare.domain.usecase

import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.data.repository.GreenhouseRepository
import link.agroculturescare.data.repository.GreenhouseHistoryRepository
import link.agroculturescare.domain.GreenhouseClockProvider
import link.agroculturescare.domain.exception.WeatherServiceException
import link.agroculturescare.greenhouse.model.*
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.hours

class LoadGreenhouseUseCase(
    private val repository: GreenhouseRepository,
    private val clockProvider: GreenhouseClockProvider,
    context: CoroutineContext,
    resolver: ExceptionsResolver,
    private val weather: UseCase<Unit, WeatherOverview>? = null,
    private val historyRepository: GreenhouseHistoryRepository? = null,
) : BaseUseCase<GreenhouseScenario, GreenhouseSnapshot>(context, resolver) {
    override suspend fun executeActual(param: GreenhouseScenario): GreenhouseSnapshot {
        val snapshot = repository.load(param)
        val now = clockProvider.now()
        val readings = snapshot.readings.map { reading ->
            val measuredAt = reading.measuredAt
            if (reading.status == SensorStatus.CURRENT &&
                (measuredAt == null || now - measuredAt > 15.minutes)
            ) reading.copy(status = SensorStatus.STALE) else reading
        }
        val events = readings.mapNotNull { reading ->
            val value = reading.value ?: return@mapNotNull null
            if (reading.status != SensorStatus.CURRENT) return@mapNotNull null
            when {
                reading.metric == GreenhouseMetric.AIR_TEMPERATURE && value >= 30.0 -> GreenhouseEvent.OVERHEAT
                reading.metric == GreenhouseMetric.SOIL_TEMPERATURE && value <= 10.0 -> GreenhouseEvent.COLD_SOIL
                reading.metric == GreenhouseMetric.SOIL_MOISTURE && value <= 20.0 -> GreenhouseEvent.DRY_SOIL
                else -> null
            }
        }
        val currentSamples = readings.mapNotNull { reading ->
            val measuredAt = reading.measuredAt
            if (reading.status != SensorStatus.CURRENT || reading.value == null || measuredAt == null) null
            else GreenhouseSample(reading.metric, measuredAt, reading.value)
        }
        val incoming = if (snapshot.measurementOrigin == MeasurementOrigin.DEVICE) snapshot.history + currentSamples else currentSamples
        val since = now - 24.hours
        val history = historyRepository?.storeAndRead(StoreSensorHistoryParams(
            origin = snapshot.measurementOrigin,
            scenario = param,
            samples = incoming.filter { it.measuredAt in since..now },
            since = since,
            until = now,
        )) ?: snapshot.history
        val result = weather?.execute(Unit)
        coroutineContext.ensureActive()
        return if (result == null) {
            snapshot.copy(readings = readings, events = events, history = history)
        } else result.fold(
            onSuccess = { snapshot.copy(readings = readings, events = events, history = history, weather = it, weatherFailure = null) },
            onFailure = {
                snapshot.copy(readings = readings, events = events, history = history, weather = null,
                    weatherFailure = (it as? WeatherServiceException)?.failure ?: WeatherFailure.NETWORK)
            },
        )
    }
}
