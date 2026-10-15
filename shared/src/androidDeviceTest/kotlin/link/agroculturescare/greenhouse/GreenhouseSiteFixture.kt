package link.agroculturescare.greenhouse

import androidx.lifecycle.SavedStateHandle
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.greenhouse.flow.GreenhouseViewModel
import link.agroculturescare.greenhouse.flow.di.greenhouseUiFlowModule
import link.agroculturescare.greenhouse.model.*
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.time.Instant

internal class GreenhouseSiteFixture {
    // Retained by this test fixture, never registered with GlobalContext or owned by Compose.
    val container = koinApplication {
        modules(greenhouseUiFlowModule, module { single { SavedStateHandle() } })
    }
    val initialTime = Instant.parse("2026-10-11T12:00:00Z")
    val recoveredTime = Instant.parse("2026-10-11T12:05:00Z")
    val initial = GreenhouseSnapshot(
        readings = listOf(
            SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 35.1, initialTime, SensorStatus.CURRENT, "sensor-air", "simulator-1", "zone-1"),
            SensorReading(GreenhouseMetric.AIR_HUMIDITY, 61.2, initialTime, SensorStatus.CURRENT, "sensor-humidity", "simulator-1", "zone-1"),
            SensorReading(GreenhouseMetric.SOIL_TEMPERATURE, 19.3, initialTime, SensorStatus.CURRENT, "sensor-soil", "simulator-1", "zone-1"),
            SensorReading(GreenhouseMetric.SOIL_MOISTURE, 0.0, initialTime, SensorStatus.CURRENT, "sensor-moisture", "simulator-1", "zone-1"),
        ),
        history = listOf(GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, Instant.parse("2026-10-11T11:55:00Z"), 34.9),
            GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, initialTime, 35.1)),
        weather = null, events = listOf(GreenhouseEvent.OVERHEAT, GreenhouseEvent.DRY_SOIL),
        measurementOrigin = MeasurementOrigin.SIMULATOR, zoneId = "zone-1", zoneName = "QA участок",
        deviceId = "simulator-1", deviceName = "QA симулятор",
    )
    val recovered = initial.copy(
        readings = listOf(
            SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 25.2, recoveredTime, SensorStatus.CURRENT, "sensor-air", "simulator-1", "zone-1"),
            SensorReading(GreenhouseMetric.AIR_HUMIDITY, 65.8, recoveredTime, SensorStatus.CURRENT, "sensor-humidity", "simulator-1", "zone-1"),
            SensorReading(GreenhouseMetric.SOIL_TEMPERATURE, 19.4, recoveredTime, SensorStatus.CURRENT, "sensor-soil", "simulator-1", "zone-1"),
            SensorReading(GreenhouseMetric.SOIL_MOISTURE, 42.1, recoveredTime, SensorStatus.CURRENT, "sensor-moisture", "simulator-1", "zone-1"),
        ), history = initial.history + GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, recoveredTime, 25.2), events = emptyList(),
    )
    val requests = CopyOnWriteArrayList<GreenhouseSiteRequest>()
    val forbiddenCalls = CopyOnWriteArrayList<String>()
    val model = AtomicReference<GreenhouseViewModel>()
    val useCases = object : GreenhouseUseCases {
        override val load: UseCase<LoadGreenhouseParams, GreenhouseSnapshot>
            get() = object : UseCase<LoadGreenhouseParams, GreenhouseSnapshot> {
                override suspend fun execute(param: LoadGreenhouseParams): Result<GreenhouseSnapshot> {
                    val request = GreenhouseSiteRequest(param.scenario)
                    requests += request
                    return request.reply.await()
                }
            }
        override val locate: UseCase<Boolean, WeatherLocation?>
            get() { forbiddenCalls += "location"; error("This telemetry fixture must not request device location") }
    }

    fun releaseReplies() { requests.forEach { it.reply.cancel() } }

    fun dispose() {
        releaseReplies()
        container.close()
        model.set(null)
    }
}
