package link.agroculturescare.greenhouse.model

data class GreenhouseSnapshot(
    val readings: List<SensorReading>,
    val history: List<GreenhouseSample>,
    val weather: WeatherOverview?,
    val events: List<GreenhouseEvent> = emptyList(),
    val weatherFailure: WeatherFailure? = null,
    val measurementOrigin: MeasurementOrigin = MeasurementOrigin.DEMO,
    val zoneId: String? = null,
    val zoneName: String? = null,
    val deviceId: String? = null,
    val deviceName: String? = null,
    val isPreviousMeasurement: Boolean = false,
    val telemetryFailure: TelemetryFailure? = null,
    val serverEvents: List<ServerGreenhouseEvent> = emptyList(),
    val historyPeriod: GreenhouseHistoryPeriod = GreenhouseHistoryPeriod.DAY,
    val historyWindowEnd: kotlin.time.Instant? = null,
    val connectionStatus: SiteConnectionStatus? = null,
    val eventsConfigured: Boolean = true,
)
