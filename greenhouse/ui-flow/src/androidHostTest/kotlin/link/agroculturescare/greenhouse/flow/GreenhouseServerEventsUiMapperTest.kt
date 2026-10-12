package link.agroculturescare.greenhouse.flow

import kotlinx.collections.immutable.persistentListOf
import kotlinx.datetime.TimeZone
import link.agroculturescare.greenhouse.model.*
import kotlin.test.*
import kotlin.time.Instant

internal class GreenhouseServerEventsUiMapperTest {
    private val mapper = GreenhouseUiMapperImpl(TimeZone.UTC)
    private val event = ServerGreenhouseEvent("episode-17", "zone-1", "pc-9", "air", GreenhouseMetric.AIR_TEMPERATURE, "celsius",
        GreenhouseEvent.OVERHEAT, ServerEventStatus.ACTIVE, Instant.parse("2026-01-02T03:02:11Z"), Instant.parse("2026-01-02T03:03:01Z"),
        null, Instant.parse("2026-01-02T03:04:05Z"), 31.26, ServerEventDataQuality.CURRENT, 30.14, 28.26, 45, 20)
    private val expected = ServerGreenhouseEventUiModel("episode-17", GreenhouseEvent.OVERHEAT, GreenhouseMetric.AIR_TEMPERATURE,
        ServerEventStatus.ACTIVE, ServerEventDataQuality.CURRENT, "02.01 03:02:11", "02.01 03:03:01", null, "02.01 03:04:05",
        "31.3", "30.1", "28.3", "45", "20")
    private fun snapshot(events: List<ServerGreenhouseEvent>) = GreenhouseSnapshot(emptyList(), emptyList(), null,
        measurementOrigin = MeasurementOrigin.SIMULATOR, zoneName = "QA bed", deviceName = "QA PC", serverEvents = events)

    @Test
    fun `when ordered active unknown recovered episodes map then evidence includes second precision`() {
        val unknown = event.copy(id = "unknown-23", quality = ServerEventDataQuality.UNKNOWN, lastValue = 0.0)
        val recovered = event.copy(id = "recovered-41", state = ServerEventStatus.RECOVERED,
            recoveredAt = Instant.parse("2026-01-02T03:04:29Z"), lastMeasuredAt = Instant.parse("2026-01-02T03:04:29Z"))
        assertEquals(persistentListOf(expected,
            expected.copy(id = "unknown-23", quality = ServerEventDataQuality.UNKNOWN, lastValue = "0.0"),
            expected.copy(id = "recovered-41", state = ServerEventStatus.RECOVERED, recoveredAt = "02.01 03:04:29", lastMeasuredAt = "02.01 03:04:29")),
            mapper.map(snapshot(listOf(event, unknown, recovered))).serverEvents)
    }
    @Test
    fun `when original source list changes then immutable server episodes survive`() {
        val list = mutableListOf(event)
        val data = mapper.map(snapshot(list))
        list.clear()
        assertEquals(persistentListOf(expected), data.serverEvents)
    }
    @Test
    fun `when measurements become previous then no server episode status is exposed as current`() {
        val data = mapper.map(snapshot(listOf(event)))
        assertEquals(data.copy(isPreviousMeasurement = true, serverEvents = persistentListOf()), data.asPreviousMeasurements())
    }
}
