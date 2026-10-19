package link.agroculturescare.greenhouse.flow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import link.agroculturescare.greenhouse.model.GreenhouseEvent
import link.agroculturescare.greenhouse.model.GreenhouseMetric
import link.agroculturescare.greenhouse.model.GreenhouseScenario
import link.agroculturescare.greenhouse.model.GreenhouseHistoryPeriod
import link.agroculturescare.greenhouse.model.SensorStatus
import link.agroculturescare.greenhouse.model.MeasurementOrigin
import link.agroculturescare.greenhouse.model.WeatherFailure
import link.agroculturescare.greenhouse.model.ServerEventStatus
import link.agroculturescare.greenhouse.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

class GreenhouseResources {
    val raw = Res.string.greenhouse_raw
    val calibratedIndexHint = Res.string.greenhouse_calibrated_index_hint
    val eventsUnconfigured = Res.string.greenhouse_events_unconfigured
    val deviceEventsHint = Res.string.greenhouse_device_events_hint
    val usbEventHint = Res.string.greenhouse_usb_event_hint
    fun sourceTitle(origin: MeasurementOrigin) = when (origin) {
        MeasurementOrigin.DEMO -> demo
        MeasurementOrigin.SIMULATOR -> simulator
        MeasurementOrigin.DEVICE -> Res.string.greenhouse_device_source
        MeasurementOrigin.FIXTURE -> Res.string.greenhouse_fixture_source
    }
    fun sourceHint(origin: MeasurementOrigin) = when (origin) {
        MeasurementOrigin.DEMO -> demoHint
        MeasurementOrigin.SIMULATOR -> simulatorHint
        MeasurementOrigin.DEVICE -> Res.string.greenhouse_device_hint
        MeasurementOrigin.FIXTURE -> Res.string.greenhouse_fixture_hint
    }
    fun connection(status: link.agroculturescare.greenhouse.model.SiteConnectionStatus) = when (status) {
        link.agroculturescare.greenhouse.model.SiteConnectionStatus.CONNECTED -> Res.string.greenhouse_usb_connected
        link.agroculturescare.greenhouse.model.SiteConnectionStatus.DISCONNECTED -> Res.string.greenhouse_usb_disconnected
        link.agroculturescare.greenhouse.model.SiteConnectionStatus.WAITING -> Res.string.greenhouse_usb_waiting
    }
    val accessTitle = Res.string.greenhouse_access_title
    val accessAuthorized = Res.string.greenhouse_access_authorized
    val accessHint = Res.string.greenhouse_access_hint
    val accessPair = Res.string.greenhouse_access_pair
    val accessRequired = Res.string.greenhouse_access_required
    fun accessError(error: SiteAccessUIError) = when (error) {
        SiteAccessUIError.CODE -> Res.string.greenhouse_push_bad_code
        SiteAccessUIError.RATE_LIMIT -> Res.string.greenhouse_push_rate
        SiteAccessUIError.CONNECTION -> Res.string.greenhouse_site_connection_error
        SiteAccessUIError.SERVICE -> Res.string.greenhouse_site_service_error
        SiteAccessUIError.UNKNOWN -> Res.string.greenhouse_access_error
    }
    val title = Res.string.greenhouse_tab
    val demo = Res.string.greenhouse_demo
    val demoHint = Res.string.greenhouse_demo_hint
    val refresh = Res.string.greenhouse_refresh
    val scenarios = Res.string.greenhouse_scenarios
    val noValue = Res.string.greenhouse_no_value
    val celsius = Res.string.greenhouse_celsius
    val percent = Res.string.greenhouse_percent
    val measured = Res.string.greenhouse_measured
    val soilIndex = Res.string.greenhouse_soil_index
    val history = Res.string.greenhouse_history
    val historyHint = Res.string.greenhouse_history_hint
    val noHistory = Res.string.greenhouse_no_history
    val chartDescription = Res.string.greenhouse_chart_description
    val range = Res.string.greenhouse_range
    val weather = Res.string.greenhouse_weather
    val weatherLive = Res.string.greenhouse_weather_live
    val weatherLocation = Res.string.greenhouse_weather_location
    val weatherLatitude = Res.string.greenhouse_weather_latitude
    val weatherLongitude = Res.string.greenhouse_weather_longitude
    val weatherUnavailable = Res.string.greenhouse_weather_unavailable
    val weatherLiveHint = Res.string.greenhouse_weather_live_hint
    val forecastLive = Res.string.greenhouse_forecast_live
    val rainUnknown = Res.string.greenhouse_rain_unknown
    val locationTitle = Res.string.greenhouse_location_title
    val locationAction = Res.string.greenhouse_location_action
    val weatherNow = Res.string.greenhouse_weather_now
    val forecast = Res.string.greenhouse_forecast
    val rain = Res.string.greenhouse_rain
    val weatherHint = Res.string.greenhouse_weather_hint
    val events = Res.string.greenhouse_events
    val noEvents = Res.string.greenhouse_no_events
    val eventsHint = Res.string.greenhouse_events_hint
    val loadError = Res.string.greenhouse_load_error
    val cached = Res.string.greenhouse_cached
    val loading = Res.string.greenhouse_loading
    val simulator = Res.string.greenhouse_simulator
    val simulatorHint = Res.string.greenhouse_simulator_hint
    val zone = Res.string.greenhouse_zone
    val device = Res.string.greenhouse_device
    val previous = Res.string.greenhouse_previous
    val previousReading = Res.string.greenhouse_previous_reading
    val previousHint = Res.string.greenhouse_previous_hint
    val previousHistory = Res.string.greenhouse_previous_history
    val previousEvents = Res.string.greenhouse_previous_events
    val noServerEvents = Res.string.greenhouse_no_server_events
    val serverEventsHint = Res.string.greenhouse_server_events_hint
    val serverEventUnknown = Res.string.greenhouse_server_event_unknown
    val serverEventStarted = Res.string.greenhouse_server_event_started
    val serverEventActivated = Res.string.greenhouse_server_event_activated
    val serverEventRecovered = Res.string.greenhouse_server_event_recovered
    val serverEventLast = Res.string.greenhouse_server_event_last
    val pushTitle = Res.string.greenhouse_push_title
    val pushCode = Res.string.greenhouse_push_code
    val pushPairingHint = Res.string.greenhouse_push_pairing_hint
    val pushEnable = Res.string.greenhouse_push_enable
    val pushDisable = Res.string.greenhouse_push_disable
    val pushHint = Res.string.greenhouse_push_hint
    val pushSyncPending = Res.string.greenhouse_push_sync_pending
    fun pushStatus(state: PushUIState) = when {
        !state.supported -> Res.string.greenhouse_push_unsupported
        !state.permissionGranted && state.enabled -> Res.string.greenhouse_push_permission
        state.enabled -> Res.string.greenhouse_push_enabled
        else -> Res.string.greenhouse_push_disabled
    }
    fun pushError(error: PushUIError) = when (error) {
        PushUIError.PAIRING_CODE -> Res.string.greenhouse_push_bad_code
        PushUIError.RATE_LIMIT -> Res.string.greenhouse_push_rate
        PushUIError.INVALID_BINDING -> Res.string.greenhouse_push_repair
        PushUIError.SERVER_NOT_CONFIGURED -> Res.string.greenhouse_push_server_config
        PushUIError.FIREBASE -> Res.string.greenhouse_push_firebase
        PushUIError.CONNECTION -> Res.string.greenhouse_push_connection
        PushUIError.SERVICE -> Res.string.greenhouse_push_service
        PushUIError.PERMISSION -> Res.string.greenhouse_push_permission
        PushUIError.UNKNOWN -> Res.string.greenhouse_push_unknown
    }

    fun serverEventState(state: ServerEventStatus) = when (state) {
        ServerEventStatus.ACTIVE -> Res.string.greenhouse_server_event_active
        ServerEventStatus.RECOVERED -> Res.string.greenhouse_server_event_resolved
    }
    fun serverEventTitle(rule: GreenhouseEvent) = when (rule) {
        GreenhouseEvent.OVERHEAT -> Res.string.greenhouse_server_overheat
        GreenhouseEvent.COLD_SOIL -> Res.string.greenhouse_server_cold_soil
        GreenhouseEvent.DRY_SOIL -> Res.string.greenhouse_server_dry_soil
        GreenhouseEvent.USB_DISCONNECTED -> Res.string.greenhouse_usb_event_title
    }
    fun serverEventThreshold(rule: GreenhouseEvent) = if (rule == GreenhouseEvent.OVERHEAT)
        Res.string.greenhouse_server_event_high_threshold else Res.string.greenhouse_server_event_low_threshold
    fun serverEventRecoveryThreshold(rule: GreenhouseEvent) = if (rule == GreenhouseEvent.OVERHEAT)
        Res.string.greenhouse_server_event_low_recovery else Res.string.greenhouse_server_event_high_recovery

    @Composable
    fun eventValue(metric: GreenhouseMetric, value: String): String =
        (if (metric == GreenhouseMetric.SOIL_MOISTURE || metric == GreenhouseMetric.AIR_HUMIDITY) percent else celsius).getString(value)

    fun history(origin: MeasurementOrigin, period: GreenhouseHistoryPeriod = GreenhouseHistoryPeriod.DAY) =
        if (origin == MeasurementOrigin.DEVICE || origin == MeasurementOrigin.FIXTURE) {
            if (period == GreenhouseHistoryPeriod.WEEK) Res.string.greenhouse_device_week else Res.string.greenhouse_device_day
        } else if (period == GreenhouseHistoryPeriod.WEEK) {
            if (origin == MeasurementOrigin.DEMO) Res.string.greenhouse_history_week_demo else Res.string.greenhouse_history_week_server
        } else if (origin == MeasurementOrigin.DEMO) history else Res.string.greenhouse_history_server
    fun historyPeriod(period: GreenhouseHistoryPeriod) = if (period == GreenhouseHistoryPeriod.DAY)
        Res.string.greenhouse_history_day_choice else Res.string.greenhouse_history_week_choice
    fun historyResolution(period: GreenhouseHistoryPeriod) = if (period == GreenhouseHistoryPeriod.DAY)
        Res.string.greenhouse_history_day_resolution else Res.string.greenhouse_history_week_resolution
    fun historyHint(origin: MeasurementOrigin) = when (origin) {
        MeasurementOrigin.DEMO -> historyHint
        MeasurementOrigin.SIMULATOR -> Res.string.greenhouse_history_server_hint
        MeasurementOrigin.DEVICE -> Res.string.greenhouse_device_history_hint
        MeasurementOrigin.FIXTURE -> Res.string.greenhouse_fixture_hint
    }
    fun events(origin: MeasurementOrigin) = if (origin == MeasurementOrigin.DEMO) events else Res.string.greenhouse_events_server
    fun error(error: GreenhouseUIError, origin: MeasurementOrigin) = when (error) {
        GreenhouseUIError.CONNECTION_FAILED -> Res.string.greenhouse_site_connection_error
        GreenhouseUIError.TIMEOUT -> Res.string.greenhouse_site_timeout
        GreenhouseUIError.SERVER_FAILED -> Res.string.greenhouse_site_service_error
        GreenhouseUIError.INVALID_RESPONSE -> Res.string.greenhouse_site_invalid_response
        GreenhouseUIError.ACCESS_REQUIRED -> Res.string.greenhouse_access_required
        GreenhouseUIError.LOAD_FAILED -> if (origin == MeasurementOrigin.DEMO) loadError else Res.string.greenhouse_site_load_error
    }

    fun metric(metric: GreenhouseMetric): StringResource = when (metric) {
        GreenhouseMetric.AIR_TEMPERATURE -> Res.string.greenhouse_air_temperature
        GreenhouseMetric.AIR_HUMIDITY -> Res.string.greenhouse_air_humidity
        GreenhouseMetric.SOIL_TEMPERATURE -> Res.string.greenhouse_soil_temperature
        GreenhouseMetric.SOIL_MOISTURE -> Res.string.greenhouse_soil_moisture
    }

    fun scenario(scenario: GreenhouseScenario): StringResource = when (scenario) {
        GreenhouseScenario.NORMAL -> Res.string.greenhouse_normal
        GreenhouseScenario.HOT_AND_DRY -> Res.string.greenhouse_hot
        GreenhouseScenario.STALE -> Res.string.greenhouse_stale
        GreenhouseScenario.NOT_INSTALLED -> Res.string.greenhouse_missing
        GreenhouseScenario.CONNECTION_ERROR -> Res.string.greenhouse_connection
    }

    fun status(status: SensorStatus): StringResource = when (status) {
        SensorStatus.CURRENT -> Res.string.greenhouse_current
        SensorStatus.STALE -> Res.string.greenhouse_stale_status
        SensorStatus.ERROR -> Res.string.greenhouse_sensor_error
        SensorStatus.NOT_INSTALLED -> Res.string.greenhouse_not_installed
        SensorStatus.UNCALIBRATED -> Res.string.greenhouse_uncalibrated
        SensorStatus.WAITING -> Res.string.greenhouse_waiting_reading
    }

    fun event(event: GreenhouseEvent): StringResource = when (event) {
        GreenhouseEvent.OVERHEAT -> Res.string.greenhouse_overheat
        GreenhouseEvent.COLD_SOIL -> Res.string.greenhouse_cold_soil
        GreenhouseEvent.DRY_SOIL -> Res.string.greenhouse_dry_soil
        GreenhouseEvent.USB_DISCONNECTED -> Res.string.greenhouse_usb_event_title
    }

    fun weatherFailure(failure: WeatherFailure): StringResource = when (failure) {
        WeatherFailure.NOT_CONFIGURED -> Res.string.greenhouse_weather_not_configured
        WeatherFailure.AUTHORIZATION -> Res.string.greenhouse_weather_authorization
        WeatherFailure.RATE_LIMIT -> Res.string.greenhouse_weather_rate_limit
        WeatherFailure.NETWORK -> Res.string.greenhouse_weather_network
        WeatherFailure.SERVICE -> Res.string.greenhouse_weather_service
        WeatherFailure.INVALID_RESPONSE -> Res.string.greenhouse_weather_invalid
    }

    fun location(status: GreenhouseLocationStatus): StringResource = when (status) {
        GreenhouseLocationStatus.NEEDS_PERMISSION -> Res.string.greenhouse_location_permission
        GreenhouseLocationStatus.LOCATING -> Res.string.greenhouse_location_locating
        GreenhouseLocationStatus.PERMISSION_DENIED -> Res.string.greenhouse_location_denied
        GreenhouseLocationStatus.UNAVAILABLE -> Res.string.greenhouse_location_unavailable
        GreenhouseLocationStatus.READY -> Res.string.greenhouse_location_title
    }
}

internal val LocalGreenhouseResources = staticCompositionLocalOf { GreenhouseResources() }

@Composable
internal fun ProvideGreenhouseResources(resources: GreenhouseResources, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalGreenhouseResources provides resources, content = content)
}

@Composable
internal fun StringResource.getString(vararg args: Any): String = stringResource(this, *args)
