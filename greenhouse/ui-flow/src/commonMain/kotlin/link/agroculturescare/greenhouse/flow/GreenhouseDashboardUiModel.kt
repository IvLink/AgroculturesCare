package link.agroculturescare.greenhouse.flow

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import link.agroculturescare.greenhouse.model.GreenhouseEvent
import link.agroculturescare.greenhouse.model.WeatherDataSource
import link.agroculturescare.greenhouse.model.WeatherFailure
import link.agroculturescare.greenhouse.model.MeasurementOrigin
import link.agroculturescare.greenhouse.model.GreenhouseHistoryPeriod

@Immutable
data class GreenhouseDashboardUiModel(
    val readings: ImmutableList<GreenhouseReadingUiModel>,
    val history: ImmutableList<GreenhouseChartPointUiModel>,
    val weatherTime: String?,
    val weatherTemperature: String?,
    val weatherHumidity: String?,
    val forecast: ImmutableList<GreenhouseForecastUiModel>,
    val events: ImmutableList<GreenhouseEvent>,
    val weatherSource: WeatherDataSource? = WeatherDataSource.DEMO,
    val weatherFailure: WeatherFailure? = null,
    val weatherLocation: String? = null,
    val weatherApiLocation: String? = null,
    val weatherLatitude: String? = null,
    val weatherLongitude: String? = null,
    val weatherFetchedAt: String? = null,
    val measurementOrigin: MeasurementOrigin = MeasurementOrigin.DEMO,
    val zoneName: String? = null,
    val deviceName: String? = null,
    val isPreviousMeasurement: Boolean = false,
    val serverEvents: ImmutableList<ServerGreenhouseEventUiModel> = persistentListOf(),
    val historyPeriod: GreenhouseHistoryPeriod = GreenhouseHistoryPeriod.DAY,
    val historyWindowEndMillis: Long? = null,
    val historyStartTime: String? = null,
    val historyEndTime: String? = null,
    val connectionStatus: link.agroculturescare.greenhouse.model.SiteConnectionStatus? = null,
    val eventsConfigured: Boolean = true,
)
