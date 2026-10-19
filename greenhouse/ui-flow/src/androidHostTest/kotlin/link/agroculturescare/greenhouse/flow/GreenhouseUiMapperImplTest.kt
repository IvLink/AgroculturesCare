package link.agroculturescare.greenhouse.flow

import kotlinx.collections.immutable.persistentListOf
import kotlinx.datetime.TimeZone
import link.agroculturescare.greenhouse.model.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

internal class GreenhouseUiMapperImplTest {
    private val time = Instant.parse("2026-01-02T03:04:00Z")

    @Test
    fun `when week frame maps then true timestamps and full window labels survive timezone formatting`() {
        val snapshot = GreenhouseSnapshot(emptyList(), listOf(GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE,time,0.0)),
            null, historyPeriod = GreenhouseHistoryPeriod.WEEK, historyWindowEnd = time)
        val mapped = GreenhouseUiMapperImpl(TimeZone.UTC).map(snapshot)
        assertEquals(GreenhouseHistoryPeriod.WEEK,mapped.historyPeriod)
        assertEquals(time.toEpochMilliseconds(),mapped.historyWindowEndMillis)
        assertEquals("26.12 03:04",mapped.historyStartTime)
        assertEquals("02.01 03:04",mapped.historyEndTime)
        assertEquals(time.toEpochMilliseconds(),mapped.history.single().measuredAtMillis)
        assertEquals(0f,mapped.history.single().value)
    }
    private val mapper = GreenhouseUiMapperImpl(TimeZone.UTC)

    @Test
    fun `when persistent previous snapshot is mapped then previous flag metadata stale status zero and missing stay intact`() {
        val snapshot = GreenhouseSnapshot(
            listOf(SensorReading(GreenhouseMetric.SOIL_MOISTURE, 0.0, time, SensorStatus.STALE),
                SensorReading(GreenhouseMetric.AIR_HUMIDITY, null, null, SensorStatus.ERROR)),
            listOf(GreenhouseSample(GreenhouseMetric.SOIL_MOISTURE, time, 0.0)), null,
            measurementOrigin = MeasurementOrigin.SIMULATOR, zoneName = "Cached bed", deviceName = "Cached PC",
            isPreviousMeasurement = true, telemetryFailure = TelemetryFailure.TIMEOUT,
        )
        assertEquals(GreenhouseDashboardUiModel(
            readings = persistentListOf(GreenhouseReadingUiModel(GreenhouseMetric.SOIL_MOISTURE, "0.0", "02.01 03:04", SensorStatus.STALE),
                GreenhouseReadingUiModel(GreenhouseMetric.AIR_HUMIDITY, null, null, SensorStatus.ERROR)),
            history = persistentListOf(GreenhouseChartPointUiModel(GreenhouseMetric.SOIL_MOISTURE, "02.01 03:04", 0f, time.toEpochMilliseconds())),
            weatherTime = null, weatherTemperature = null, weatherHumidity = null, forecast = persistentListOf(), events = persistentListOf(),
            weatherSource = null, measurementOrigin = MeasurementOrigin.SIMULATOR, zoneName = "Cached bed", deviceName = "Cached PC", isPreviousMeasurement = true,
        ), mapper.map(snapshot))
    }

    @Test
    fun `when telemetry warning is mapped then every failure has exact localized UI reason`() {
        val expected = mapOf(
            TelemetryFailure.CONNECTION to GreenhouseUIError.CONNECTION_FAILED,
            TelemetryFailure.TIMEOUT to GreenhouseUIError.TIMEOUT,
            TelemetryFailure.SERVICE to GreenhouseUIError.SERVER_FAILED,
            TelemetryFailure.INVALID_RESPONSE to GreenhouseUIError.INVALID_RESPONSE,
            TelemetryFailure.UNKNOWN to GreenhouseUIError.LOAD_FAILED,
            TelemetryFailure.ACCESS_REQUIRED to GreenhouseUIError.ACCESS_REQUIRED,
        )
        assertEquals(TelemetryFailure.entries.toSet(), expected.keys)
        expected.forEach { (failure, uiError) -> assertEquals(uiError, mapper.mapTelemetryError(failure), failure.name) }
    }

    @Test
    fun `when simulator snapshot is mapped then origin zone device and actual times are exposed without previous flag`() {
        val snapshot = GreenhouseSnapshot(
            readings = listOf(SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 0.0, time, SensorStatus.CURRENT, "sensor-1", "device-1", "zone-1")),
            history = listOf(GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, time, 0.0)), weather = null,
            measurementOrigin = MeasurementOrigin.SIMULATOR, zoneId = "zone-1", zoneName = "QA zone",
            deviceId = "device-1", deviceName = "QA PC",
        )
        assertEquals(GreenhouseDashboardUiModel(
            readings = persistentListOf(GreenhouseReadingUiModel(GreenhouseMetric.AIR_TEMPERATURE, "0.0", "02.01 03:04", SensorStatus.CURRENT)),
            history = persistentListOf(GreenhouseChartPointUiModel(GreenhouseMetric.AIR_TEMPERATURE, "02.01 03:04", 0f, time.toEpochMilliseconds())),
            weatherTime = null, weatherTemperature = null, weatherHumidity = null, forecast = persistentListOf(), events = persistentListOf(),
            weatherSource = null, measurementOrigin = MeasurementOrigin.SIMULATOR, zoneName = "QA zone", deviceName = "QA PC", isPreviousMeasurement = false,
        ), mapper.map(snapshot))
    }

    @Test
    fun `when snapshot is mapped then every ordered field is formatted without confusing null and zero`() {
        val snapshot = GreenhouseSnapshot(
            readings = listOf(
                SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 24.56, time, SensorStatus.CURRENT),
                SensorReading(GreenhouseMetric.SOIL_MOISTURE, 0.0, time, SensorStatus.STALE),
                SensorReading(GreenhouseMetric.SOIL_TEMPERATURE, null, null, SensorStatus.NOT_INSTALLED),
                SensorReading(GreenhouseMetric.AIR_HUMIDITY, 67.12, time, SensorStatus.ERROR),
            ),
            history = listOf(
                GreenhouseSample(GreenhouseMetric.SOIL_MOISTURE, time, 0.0),
                GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, time, 23.45),
                GreenhouseSample(GreenhouseMetric.SOIL_TEMPERATURE, time, null),
            ),
            weather = WeatherOverview(time, -2.34, 71.26, listOf(
                WeatherForecast(Instant.parse("2026-01-02T06:07:00Z"), 4.56, 0.42),
                WeatherForecast(Instant.parse("2026-01-02T09:08:00Z"), -1.23, 0.0),
            )),
            events = listOf(GreenhouseEvent.DRY_SOIL, GreenhouseEvent.OVERHEAT),
        )
        assertEquals(GreenhouseDashboardUiModel(
            readings = persistentListOf(
                GreenhouseReadingUiModel(GreenhouseMetric.AIR_TEMPERATURE, "24.6", "02.01 03:04", SensorStatus.CURRENT),
                GreenhouseReadingUiModel(GreenhouseMetric.SOIL_MOISTURE, "0.0", "02.01 03:04", SensorStatus.STALE),
                GreenhouseReadingUiModel(GreenhouseMetric.SOIL_TEMPERATURE, null, null, SensorStatus.NOT_INSTALLED),
                GreenhouseReadingUiModel(GreenhouseMetric.AIR_HUMIDITY, "67.1", "02.01 03:04", SensorStatus.ERROR),
            ),
            history = persistentListOf(
                GreenhouseChartPointUiModel(GreenhouseMetric.SOIL_MOISTURE, "02.01 03:04", 0f, time.toEpochMilliseconds()),
                GreenhouseChartPointUiModel(GreenhouseMetric.AIR_TEMPERATURE, "02.01 03:04", 23.45f, time.toEpochMilliseconds()),
                GreenhouseChartPointUiModel(GreenhouseMetric.SOIL_TEMPERATURE, "02.01 03:04", null, time.toEpochMilliseconds()),
            ),
            weatherTime = "02.01 03:04",
            weatherTemperature = "-2.3",
            weatherHumidity = "71.3",
            forecast = persistentListOf(GreenhouseForecastUiModel("02.01 06:07", "4.6", 42), GreenhouseForecastUiModel("02.01 09:08", "-1.2", 0)),
            events = persistentListOf(GreenhouseEvent.DRY_SOIL, GreenhouseEvent.OVERHEAT),
        ), mapper.map(snapshot))
    }

    @Test
    fun `when timezone changes then observation history and forecast roll into local date consistently`() {
        val late = Instant.parse("2026-12-31T22:05:00Z")
        val snapshot = GreenhouseSnapshot(
            listOf(SensorReading(GreenhouseMetric.AIR_HUMIDITY, 50.0, late, SensorStatus.CURRENT)),
            listOf(GreenhouseSample(GreenhouseMetric.AIR_HUMIDITY, late, 49.0)),
            WeatherOverview(late, 20.0, 60.0, listOf(WeatherForecast(late, 19.0, 1.0))),
        )
        val mapped = GreenhouseUiMapperImpl(TimeZone.of("UTC+03:00")).map(snapshot)
        assertEquals("01.01 01:05", mapped.readings.single().measuredAt)
        assertEquals(GreenhouseChartPointUiModel(GreenhouseMetric.AIR_HUMIDITY, "01.01 01:05", 49f, late.toEpochMilliseconds()), mapped.history.single())
        assertEquals("01.01 01:05", mapped.weatherTime)
        assertEquals(GreenhouseForecastUiModel("01.01 01:05", "19.0", 100), mapped.forecast.single())
    }

    @Test
    fun `when source lists later mutate then mapped dashboard remains an immutable snapshot`() {
        val readings = mutableListOf(SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 22.0, time, SensorStatus.CURRENT))
        val history = mutableListOf(GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, time, 21.0))
        val forecast = mutableListOf(WeatherForecast(time, 19.0, 0.1))
        val events = mutableListOf(GreenhouseEvent.OVERHEAT)
        val mapped = mapper.map(GreenhouseSnapshot(readings, history, WeatherOverview(time, 20.0, 70.0, forecast), events))
        readings.clear(); history.clear(); forecast.clear(); events.clear()
        assertEquals(persistentListOf(GreenhouseReadingUiModel(GreenhouseMetric.AIR_TEMPERATURE, "22.0", "02.01 03:04", SensorStatus.CURRENT)), mapped.readings)
        assertEquals(persistentListOf(GreenhouseChartPointUiModel(GreenhouseMetric.AIR_TEMPERATURE, "02.01 03:04", 21f, time.toEpochMilliseconds())), mapped.history)
        assertEquals(persistentListOf(GreenhouseForecastUiModel("02.01 03:04", "19.0", 10)), mapped.forecast)
        assertEquals(persistentListOf(GreenhouseEvent.OVERHEAT), mapped.events)
    }

    @Test
    fun `when load error is mapped then exact recoverable UI error is returned`() {
        assertEquals(GreenhouseUIError.LOAD_FAILED, mapper.mapError(IllegalStateException("offline")))
    }

    @Test
    fun `when weather is unavailable then mapper exposes failure with no demo values`() {
        val mapped = mapper.map(GreenhouseSnapshot(emptyList(), emptyList(), null, weatherFailure = WeatherFailure.AUTHORIZATION))
        assertEquals(GreenhouseDashboardUiModel(persistentListOf(), persistentListOf(), null, null, null, persistentListOf(), persistentListOf(), weatherSource = null, weatherFailure = WeatherFailure.AUTHORIZATION), mapped)
    }

    @Test
    fun `when real weather has ten forecast points then mapper preserves metadata and only first eight with nullable rain`() {
        val forecast = (0..9).map { index -> WeatherForecast(time + kotlin.time.Duration.parse("${index}h"), index + 1.2, if (index == 0) null else 0.5) }
        val weather = WeatherOverview(time, 11.25, 78.9, forecast, WeatherDataSource.OPENWEATHER, WeatherLocation(-12.3000049, 45.600007, "Configured"), "API name", Instant.parse("2026-01-02T04:05:00Z"))
        val mapped = mapper.map(GreenhouseSnapshot(emptyList(), emptyList(), weather))
        assertEquals(WeatherDataSource.OPENWEATHER, mapped.weatherSource)
        assertEquals("Configured", mapped.weatherLocation)
        assertEquals("API name", mapped.weatherApiLocation)
        assertEquals("-12.30000", mapped.weatherLatitude)
        assertEquals("45.60001", mapped.weatherLongitude)
        assertEquals("02.01 04:05", mapped.weatherFetchedAt)
        assertEquals("02.01 03:04", mapped.weatherTime)
        assertEquals((0..7).map { index -> GreenhouseForecastUiModel("02.01 ${ (index + 3).toString().padStart(2, '0')}:04", "${index + 1.2}", if (index == 0) null else 50) }, mapped.forecast)
    }
}
