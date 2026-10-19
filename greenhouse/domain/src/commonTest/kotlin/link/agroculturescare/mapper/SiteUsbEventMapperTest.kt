package link.agroculturescare.mapper

import link.agroculturescare.data.remote.SiteEventResponse
import link.agroculturescare.greenhouse.model.*
import kotlin.test.*
import kotlin.time.Instant

internal class SiteUsbEventMapperTest {
    private val device = "pico-0011223344556677"
    private val event = SiteEventResponse("usb-episode", "zone-1", device, "$device-usb", null, null,
        "usb_disconnected", "active", "2026-10-19T12:00:15Z", "2026-10-19T12:00:35Z", null,
        "2026-10-19T12:00:35Z", null, "current", null, null, 20, 10)
    private val now = Instant.parse("2026-10-19T12:01:00Z")

    @Test fun `when USB event arrives then it has no invented metric value or threshold`() {
        val mapped = event.toDomain("zone-1",device,now,emptyList())
        assertEquals(GreenhouseEvent.USB_DISCONNECTED,mapped.rule)
        assertEquals(ServerEventStatus.ACTIVE,mapped.state)
        assertNull(mapped.metric); assertNull(mapped.unit); assertNull(mapped.lastValue)
        assertNull(mapped.threshold); assertNull(mapped.recoveryThreshold)
        assertEquals(Instant.parse("2026-10-19T12:00:15Z"),mapped.startedAt)
        assertEquals(20,mapped.activationSeconds); assertEquals(10,mapped.recoverySeconds)
    }
    @Test fun `when USB recovery arrives then it retains episode identity and recovery timing`() {
        val result=event.copy(state="recovered",lastMeasuredAt=now.toString(),recoveredAt=now.toString())
            .toDomain("zone-1",device,now,emptyList())
        assertEquals(event.id,result.id)
        assertEquals(ServerEventStatus.RECOVERED,result.state)
        assertEquals(now,result.recoveredAt)
    }
    @Test fun `when USB event is malformed then sensor values aliases or instant recovery are rejected`() {
        for (bad in listOf(event.copy(metric="air_temperature"),event.copy(lastValue=0.0),event.copy(threshold=0.0),
            event.copy(sensorId="random"),event.copy(unit="celsius"),event.copy(recoveredAt=now.toString()),
            event.copy(activationSeconds=21), event.copy(state="recovered",recoveredAt="2026-10-19T12:00:36Z",lastMeasuredAt="2026-10-19T12:00:36Z"))) {
            assertFailsWith<IllegalArgumentException> { bad.toDomain("zone-1",device,now,emptyList()) }
        }
    }
}
