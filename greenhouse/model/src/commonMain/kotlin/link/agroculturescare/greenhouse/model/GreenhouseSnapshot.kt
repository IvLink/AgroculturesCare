package link.agroculturescare.greenhouse.model

data class GreenhouseSnapshot(
    val readings: List<SensorReading>,
    val history: List<GreenhouseSample>,
    val weather: WeatherOverview?,
    val events: List<GreenhouseEvent> = emptyList(),
    val weatherFailure: WeatherFailure? = null,
    val measurementOrigin: MeasurementOrigin = MeasurementOrigin.DEMO,
)
