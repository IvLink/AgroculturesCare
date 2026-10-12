package link.agroculturescare.greenhouse.flow

import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.TimeZone
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.greenhouse.model.*
import kotlin.test.*

internal class GreenhouseErrorMappingTest {
    private val mapper = GreenhouseUiMapperImpl(TimeZone.UTC)
    private val current = GreenhouseDashboardUiModel(
        readings = persistentListOf(
            GreenhouseReadingUiModel(GreenhouseMetric.AIR_TEMPERATURE, "35.1", "11.10 12:00", SensorStatus.CURRENT),
            GreenhouseReadingUiModel(GreenhouseMetric.AIR_HUMIDITY, "0.0", "11.10 11:55", SensorStatus.STALE),
            GreenhouseReadingUiModel(GreenhouseMetric.SOIL_TEMPERATURE, null, "11.10 11:58", SensorStatus.ERROR),
            GreenhouseReadingUiModel(GreenhouseMetric.SOIL_MOISTURE, null, null, SensorStatus.NOT_INSTALLED),
        ),
        history = persistentListOf(GreenhouseChartPointUiModel(GreenhouseMetric.AIR_TEMPERATURE, "11.10 11:50", 0f),
            GreenhouseChartPointUiModel(GreenhouseMetric.SOIL_MOISTURE, "11.10 11:55", null)),
        weatherTime = "11.10 11:59", weatherTemperature = "23.0", weatherHumidity = "61.0",
        forecast = persistentListOf(GreenhouseForecastUiModel("11.10 15:00", "22.0", 10)),
        events = persistentListOf(GreenhouseEvent.OVERHEAT), weatherSource = WeatherDataSource.OPENWEATHER,
        weatherLocation = "Weather location", weatherFetchedAt = "11.10 12:01",
        measurementOrigin = MeasurementOrigin.SIMULATOR, zoneName = "QA bed", deviceName = "QA PC",
    )

    @Test
    fun `when simulator refresh fails then exact measurements timestamps history and identities survive without current statuses or old events`() {
        val before = GreenhouseViewState(isLoading = true, data = current, measurementOrigin = MeasurementOrigin.SIMULATOR)
        val after = before.withLoadFailure(blocking(ErrorKeys.CONNECTION), mapper)
        assertEquals(GreenhouseViewState(
            data = current.copy(
                readings = persistentListOf(
                    GreenhouseReadingUiModel(GreenhouseMetric.AIR_TEMPERATURE, "35.1", "11.10 12:00", SensorStatus.STALE),
                    GreenhouseReadingUiModel(GreenhouseMetric.AIR_HUMIDITY, "0.0", "11.10 11:55", SensorStatus.STALE),
                    GreenhouseReadingUiModel(GreenhouseMetric.SOIL_TEMPERATURE, null, "11.10 11:58", SensorStatus.ERROR),
                    GreenhouseReadingUiModel(GreenhouseMetric.SOIL_MOISTURE, null, null, SensorStatus.NOT_INSTALLED),
                ), events = persistentListOf(), isPreviousMeasurement = true,
            ), uiError = GreenhouseUIError.CONNECTION_FAILED, measurementOrigin = MeasurementOrigin.SIMULATOR,
        ), after)
        assertSame(current.history, after.data!!.history)
        assertSame(current.forecast, after.data!!.forecast)
        assertEquals(false, current.isPreviousMeasurement, "The earlier immutable snapshot must not be mutated")
        assertEquals(SensorStatus.CURRENT, current.readings.first().status)
    }

    @Test
    fun `when simulator has never loaded then service failure is blocking without manufacturing previous data`() {
        val after = GreenhouseViewState(isLoading = true, measurementOrigin = MeasurementOrigin.SIMULATOR)
            .withLoadFailure(blocking(ErrorKeys.SERVICE, 503), mapper)
        assertEquals(GreenhouseViewState(blockingError = GreenhouseUIError.SERVER_FAILED, measurementOrigin = MeasurementOrigin.SIMULATOR), after)
        assertNull(after.data)
        assertNull(after.uiError)
    }

    @Test
    fun `when already previous measurements fail again then stale data and original times remain unchanged`() {
        val first = GreenhouseViewState(data = current, measurementOrigin = MeasurementOrigin.SIMULATOR)
            .withLoadFailure(blocking(ErrorKeys.CONNECTION), mapper)
        val next = first.copy(isLoading = true, uiError = null)
            .withLoadFailure(blocking(ErrorKeys.TIMEOUT), mapper)
        assertEquals(first.copy(uiError = GreenhouseUIError.TIMEOUT), next)
        assertEquals(current.readings.map { it.measuredAt }, next.data!!.readings.map { it.measuredAt })
        assertEquals(current.history, next.data!!.history)
    }

    @Test
    fun `when unrecoverable errors reach load presentation then they propagate instead of relabeling data`() {
        val state = GreenhouseViewState(data = current)
        val cancellation = CancellationException("cancelled refresh")
        assertSame(cancellation, assertFailsWith<CancellationException> { state.withLoadFailure(cancellation, mapper) })
        val fatal = AssertionError("mapper invariant")
        assertSame(fatal, assertFailsWith<Error> { state.withLoadFailure(fatal, mapper) })
        assertSame(current, state.data)
    }

    private fun blocking(key: String, status: Int? = null) =
        BusinessException.BlockingException(null, id = status?.toString(), key = key)
}
