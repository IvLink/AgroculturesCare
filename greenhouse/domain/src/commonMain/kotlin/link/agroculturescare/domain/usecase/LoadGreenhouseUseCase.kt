package link.agroculturescare.domain.usecase

import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.data.repository.GreenhouseRepository
import link.agroculturescare.data.repository.GreenhouseHistoryRepository
import link.agroculturescare.data.repository.GreenhouseSnapshotRepository
import link.agroculturescare.domain.GreenhouseSnapshotCacheKeyProvider
import link.agroculturescare.core.error.rethrowIfUnrecoverable
import link.agroculturescare.mapper.TelemetryFailureMapper
import link.agroculturescare.mapper.TelemetryFailureMapperImpl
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
    private val snapshotRepository: GreenhouseSnapshotRepository? = null,
    private val snapshotKeyProvider: GreenhouseSnapshotCacheKeyProvider? = null,
    private val failureMapper: TelemetryFailureMapper = TelemetryFailureMapperImpl(),
) : BaseUseCase<LoadGreenhouseParams, GreenhouseSnapshot>(context, resolver) {
    override suspend fun executeActual(param: LoadGreenhouseParams): GreenhouseSnapshot {
        val key = snapshotKeyProvider?.key(param.scenario)
        val snapshot = try {
            repository.load(param.scenario, param.historyPeriod)
        } catch (failure: Exception) {
            failure.rethrowIfUnrecoverable()
            coroutineContext.ensureActive()
            return restore(key, failure, param.historyPeriod) ?: throw failure
        }
        val now = clockProvider.now()
        if (snapshot.connectionStatus == SiteConnectionStatus.WAITING) {
            val cached = try { key?.let { snapshotRepository?.load(it) } }
            catch (failure: Exception) { failure.rethrowIfUnrecoverable(); coroutineContext.ensureActive(); null }
            return (cached ?: snapshot).copy(
                readings = (cached ?: snapshot).readings.map { if (it.status == SensorStatus.CURRENT) it.copy(status = SensorStatus.STALE) else it },
                history = historyFor(cached?.history ?: emptyList(), param.historyPeriod, now),
                historyPeriod = param.historyPeriod, historyWindowEnd = now, connectionStatus = SiteConnectionStatus.WAITING,
                isPreviousMeasurement = cached != null, eventsConfigured = snapshot.eventsConfigured, serverEvents = snapshot.serverEvents, weather = null)
        }
        val readings = snapshot.readings.map { reading ->
            val measuredAt = reading.measuredAt
            if (reading.status == SensorStatus.CURRENT &&
                (measuredAt == null || now - measuredAt > 15.minutes)
            ) reading.copy(status = SensorStatus.STALE) else reading
        }
        val events = if (snapshot.measurementOrigin != MeasurementOrigin.DEMO) emptyList() else readings.mapNotNull { reading ->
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
        val incoming = if (snapshot.measurementOrigin != MeasurementOrigin.DEMO) snapshot.history + currentSamples else currentSamples
        // Retention is independent of the selected display window: a day refresh must not
        // prune previously received weekly points or overwrite them with a day-only cache.
        val since = now - 168.hours
        val archive = historyRepository?.storeAndRead(StoreSensorHistoryParams(
            origin = snapshot.measurementOrigin,
            scenario = param.scenario,
            samples = incoming.filter { it.measuredAt in since..now },
            since = since,
            until = now,
            sourceKey = key,
        )) ?: snapshot.history
        val retained = historyFor(archive, GreenhouseHistoryPeriod.WEEK, now, bucketSeconds = 300)
        val history = historyFor(retained, param.historyPeriod, now)
        val frame = snapshot.copy(historyPeriod = param.historyPeriod, historyWindowEnd = now)
        val sensorSnapshot = frame.copy(readings = readings, events = emptyList(), history = retained,
            weather = null, weatherFailure = null, isPreviousMeasurement = false, telemetryFailure = null, serverEvents = emptyList(), connectionStatus = null)
        if (key != null && snapshotRepository != null) {
            try { snapshotRepository.store(key, sensorSnapshot) }
            catch (failure: Exception) {
                failure.rethrowIfUnrecoverable()
                coroutineContext.ensureActive()
                // Optional disk cache must not discard a valid response from the server.
            }
        }
        val result = weather?.execute(Unit)
        coroutineContext.ensureActive()
        return if (result == null) {
            frame.copy(readings = readings, events = events, history = history)
        } else result.fold(
            onSuccess = { frame.copy(readings = readings, events = events, history = history, weather = it, weatherFailure = null) },
            onFailure = {
                frame.copy(readings = readings, events = events, history = history, weather = null,
                    weatherFailure = (it as? WeatherServiceException)?.failure ?: WeatherFailure.NETWORK)
            },
        )
    }

    private suspend fun restore(key: String?, failure: Throwable, period: GreenhouseHistoryPeriod): GreenhouseSnapshot? {
        if (key == null || snapshotRepository == null) return null
        val cached = try { snapshotRepository.load(key) }
        catch (cacheFailure: Exception) {
            cacheFailure.rethrowIfUnrecoverable()
            coroutineContext.ensureActive()
            null // Preserve the original server failure when the disk cache cannot be read.
        } ?: return null
        val now = clockProvider.now()
        return cached.copy(
            readings = cached.readings.map { reading ->
                if (reading.status == SensorStatus.CURRENT) reading.copy(status = SensorStatus.STALE) else reading
            },
            history = historyFor(cached.history, period, now), historyPeriod = period, historyWindowEnd = now,
            weather = null, weatherFailure = null, events = emptyList(), serverEvents = emptyList(),
            isPreviousMeasurement = true, telemetryFailure = failureMapper.map(failure),
            connectionStatus = null,
        )
    }

    private fun historyFor(samples: List<GreenhouseSample>, period: GreenhouseHistoryPeriod,
        now: kotlin.time.Instant, bucketSeconds: Int = period.bucketSeconds): List<GreenhouseSample> = samples
        .filter { it.measuredAt in (now - period.hours.hours)..now }
        .groupBy { it.metric to (it.measuredAt.epochSeconds / bucketSeconds) }
        .values.map { bucket -> bucket.maxBy { it.measuredAt } }
        .sortedWith(compareBy({ it.measuredAt }, { it.metric.ordinal }))
}
