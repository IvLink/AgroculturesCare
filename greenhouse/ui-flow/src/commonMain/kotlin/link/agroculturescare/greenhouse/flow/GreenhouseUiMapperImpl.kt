package link.agroculturescare.greenhouse.flow

import kotlinx.collections.immutable.toImmutableList
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import link.agroculturescare.greenhouse.model.GreenhouseSnapshot
import link.agroculturescare.greenhouse.model.WeatherDataSource
import link.agroculturescare.greenhouse.model.TelemetryFailure
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.greenhouse.model.SiteAccessErrorKeys
import kotlin.math.round
import kotlin.math.abs
import kotlin.time.Instant
import kotlin.time.Duration.Companion.hours

class GreenhouseUiMapperImpl(private val timeZone: TimeZone = TimeZone.currentSystemDefault()) : GreenhouseUiMapper {
    override fun map(snapshot: GreenhouseSnapshot) = GreenhouseDashboardUiModel(
        readings = snapshot.readings.map {
            GreenhouseReadingUiModel(it.metric, it.value?.number(), it.measuredAt?.time(), it.status, it.raw?.toString())
        }.toImmutableList(),
        history = snapshot.history.map {
            GreenhouseChartPointUiModel(it.metric, it.measuredAt.time(), it.value?.toFloat(), it.measuredAt.toEpochMilliseconds())
        }.toImmutableList(),
        weatherTime = snapshot.weather?.observedAt?.time(),
        weatherTemperature = snapshot.weather?.temperatureC?.number(),
        weatherHumidity = snapshot.weather?.humidityPct?.number(),
        forecast = snapshot.weather?.forecast.orEmpty().take(8).map {
            GreenhouseForecastUiModel(it.forecastAt.time(), it.temperatureC.number(), it.precipitationProbability?.let { pop -> (pop * 100).toInt() })
        }.toImmutableList(),
        events = snapshot.events.toImmutableList(),
        weatherSource = snapshot.weather?.source,
        weatherFailure = snapshot.weatherFailure,
        weatherLocation = snapshot.weather?.location?.name?.takeIf { it.isNotBlank() } ?: snapshot.weather?.apiLocationName,
        weatherApiLocation = snapshot.weather?.apiLocationName,
        weatherLatitude = snapshot.weather?.location?.latitude?.coordinate(),
        weatherLongitude = snapshot.weather?.location?.longitude?.coordinate(),
        weatherFetchedAt = snapshot.weather?.takeIf { it.source == WeatherDataSource.OPENWEATHER }?.fetchedAt?.time(),
        measurementOrigin = snapshot.measurementOrigin,
        zoneName = snapshot.zoneName,
        deviceName = snapshot.deviceName,
        isPreviousMeasurement = snapshot.isPreviousMeasurement,
        connectionStatus = snapshot.connectionStatus,
        eventsConfigured = snapshot.eventsConfigured,
        historyPeriod = snapshot.historyPeriod,
        historyWindowEndMillis = snapshot.historyWindowEnd?.toEpochMilliseconds(),
        historyStartTime = snapshot.historyWindowEnd?.let { (it - snapshot.historyPeriod.hours.hours).time() },
        historyEndTime = snapshot.historyWindowEnd?.time(),
        serverEvents = snapshot.serverEvents.map {
            ServerGreenhouseEventUiModel(it.id, it.rule, it.metric, it.state, it.quality, it.startedAt.eventTime(),
                it.activatedAt.eventTime(), it.recoveredAt?.eventTime(), it.lastMeasuredAt.eventTime(), it.lastValue?.number().orEmpty(),
                it.threshold?.number().orEmpty(), it.recoveryThreshold?.number().orEmpty(), it.activationSeconds.toString(), it.recoverySeconds.toString())
        }.toImmutableList(),
    )

    override fun mapError(failure: Throwable) = when ((failure as? BusinessException)?.key) {
        ErrorKeys.CONNECTION -> GreenhouseUIError.CONNECTION_FAILED
        ErrorKeys.TIMEOUT -> GreenhouseUIError.TIMEOUT
        ErrorKeys.SERVICE, ErrorKeys.REQUEST_REJECTED -> GreenhouseUIError.SERVER_FAILED
        ErrorKeys.INVALID_RESPONSE -> GreenhouseUIError.INVALID_RESPONSE
        SiteAccessErrorKeys.REQUIRED -> GreenhouseUIError.ACCESS_REQUIRED
        else -> GreenhouseUIError.LOAD_FAILED
    }

    private fun Double.number() = (round(this * 10) / 10).toString()
    override fun mapTelemetryError(failure: TelemetryFailure) = when (failure) {
        TelemetryFailure.CONNECTION -> GreenhouseUIError.CONNECTION_FAILED
        TelemetryFailure.TIMEOUT -> GreenhouseUIError.TIMEOUT
        TelemetryFailure.SERVICE -> GreenhouseUIError.SERVER_FAILED
        TelemetryFailure.INVALID_RESPONSE -> GreenhouseUIError.INVALID_RESPONSE
        TelemetryFailure.UNKNOWN -> GreenhouseUIError.LOAD_FAILED
        TelemetryFailure.ACCESS_REQUIRED -> GreenhouseUIError.ACCESS_REQUIRED
    }
    private fun Double.coordinate(): String {
        val scaled = round(this * 100_000).toLong()
        val magnitude = abs(scaled)
        return "${if (scaled < 0) "-" else ""}${magnitude / 100_000}.${(magnitude % 100_000).toString().padStart(5, '0')}"
    }
    private fun Instant.time(): String {
        val local = toLocalDateTime(timeZone)
        return "${local.day.toString().padStart(2, '0')}.${local.monthNumber.toString().padStart(2, '0')} " +
            "${local.hour.toString().padStart(2, '0')}:${local.minute.toString().padStart(2, '0')}"
    }
    private fun Instant.eventTime(): String = time() + ":" + toLocalDateTime(timeZone).second.toString().padStart(2, '0')
}
