package link.agroculturescare.greenhouse.flow

import kotlinx.collections.immutable.toImmutableList
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import link.agroculturescare.greenhouse.model.GreenhouseSnapshot
import link.agroculturescare.greenhouse.model.WeatherDataSource
import kotlin.math.round
import kotlin.math.abs
import kotlin.time.Instant

class GreenhouseUiMapperImpl(private val timeZone: TimeZone = TimeZone.currentSystemDefault()) : GreenhouseUiMapper {
    override fun map(snapshot: GreenhouseSnapshot) = GreenhouseDashboardUiModel(
        readings = snapshot.readings.map {
            GreenhouseReadingUiModel(it.metric, it.value?.number(), it.measuredAt?.time(), it.status)
        }.toImmutableList(),
        history = snapshot.history.map {
            GreenhouseChartPointUiModel(it.metric, it.measuredAt.time(), it.value?.toFloat())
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
    )

    override fun mapError(failure: Throwable) = GreenhouseUIError.LOAD_FAILED

    private fun Double.number() = (round(this * 10) / 10).toString()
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
}
