package link.agroculturescare.mapper

import link.agroculturescare.data.remote.*
import link.agroculturescare.greenhouse.model.*
import kotlin.test.*
import kotlin.time.Instant
import kotlin.time.Duration.Companion.seconds

internal class SiteDeviceMapperTest {
    private val board = "0011223344556677"
    private val at = Instant.parse("2026-10-19T12:00:00Z")
    private val device = "pico-fixture-$board"
    private val frame = SiteSnapshotResponse(1,"fixture",SiteIdentityResponse("zone-1","Fixture bed"),
        SiteIdentityResponse(device,"Fixture Pico"),"normal",at.toString(), listOf(
            SiteReadingResponse("air",device,"zone-1","air_temperature","celsius",23.75,at.toString(),"current"),
            SiteReadingResponse("rh",device,"zone-1","air_humidity","percent",61.25,at.toString(),"current"),
            SiteReadingResponse("soil-t",device,"zone-1","soil_temperature","celsius",-3.25,at.toString(),"current"),
            SiteReadingResponse("soil-r",device,"zone-1","soil_moisture","percent",null,at.toString(),"uncalibrated",30000)),
        emptyList(),connection="connected",lastReceivedAt=at.toString(),timestampKind="host_received_utc",eventsConfigured=false)
    private fun map(value: SiteSnapshotResponse = frame) = value.toDomain("zone-1",at,expectedOrigin=MeasurementOrigin.FIXTURE,expectedBoard=board)

    @Test fun `when fixture frame arrives then provenance raw null and connection survive without percentage`() {
        val result=map()
        assertEquals(MeasurementOrigin.FIXTURE,result.measurementOrigin)
        assertEquals(SiteConnectionStatus.CONNECTED,result.connectionStatus)
        assertFalse(result.eventsConfigured)
        val soil=result.readings.single { it.metric==GreenhouseMetric.SOIL_MOISTURE }
        assertEquals(SensorStatus.UNCALIBRATED,soil.status)
        assertNull(soil.value); assertEquals(30000,soil.raw); assertEquals(at,soil.measuredAt)
        assertEquals(-3.25,result.readings.single { it.metric==GreenhouseMetric.SOIL_TEMPERATURE }.value)
    }
    @Test fun `when source board quality or freshness contradicts pinned configuration then reject`() {
        assertFailsWith<IllegalArgumentException> { frame.toDomain("zone-1",at) }
        assertFailsWith<IllegalArgumentException> { frame.toDomain("zone-1",at,expectedOrigin=MeasurementOrigin.DEVICE,expectedBoard=board) }
        assertFailsWith<IllegalArgumentException> { frame.toDomain("zone-1",at,expectedOrigin=MeasurementOrigin.FIXTURE,expectedBoard="f".repeat(16)) }
        for (bad in listOf(frame.copy(timestampKind=null),frame.copy(connection=null),
            frame.copy(generatedAt=(at+16.seconds).toString()),frame.copy(lastReceivedAt=null))) {
            assertFailsWith<IllegalArgumentException> { map(bad) }
        }
        assertFailsWith<IllegalArgumentException> { frame.toDomain("zone-1",at+31.seconds,expectedOrigin=MeasurementOrigin.FIXTURE,expectedBoard=board) }
    }
    @Test fun `when USB is disconnected then previous raw and times survive separately from sensor error`() {
        val stale=frame.copy(connection="disconnected",readings=frame.readings.map {
            when (it.metric) { "air_temperature" -> it.copy(quality="error",value=null)
                "soil_moisture" -> it
                else -> it.copy(quality="stale") }
        })
        val result=map(stale)
        assertTrue(result.isPreviousMeasurement)
        assertEquals(SiteConnectionStatus.DISCONNECTED,result.connectionStatus)
        assertEquals(SensorStatus.ERROR,result.readings.first().status)
        assertEquals(30000,result.readings.last().raw)
        assertTrue(result.readings.all { it.measuredAt==at })
        assertFailsWith<IllegalArgumentException> { map(frame.copy(connection="disconnected")) }
    }
    @Test fun `when no sample has ever arrived then waiting is not sensor error or demo`() {
        val result=map(frame.copy(connection="waiting",lastReceivedAt=null,readings=frame.readings.map { it.copy(quality="waiting",value=null,measuredAt=null,raw=null) }))
        assertEquals(SiteConnectionStatus.WAITING,result.connectionStatus)
        assertTrue(result.readings.all { it.status==SensorStatus.WAITING && it.measuredAt==null && it.value==null })
    }
    @Test fun `when soil is calibrated then exact raw endpoints and computed percentage are required`() {
        val calibrated=frame.readings.last().copy(quality="current",raw=35000,value=50.0,dryRaw=50000,wetRaw=20000)
        val result=map(frame.copy(readings=frame.readings.dropLast(1)+calibrated))
        assertEquals(50.0,result.readings.last().value)
        assertEquals(50000,result.readings.last().dryRaw)
        for (bad in listOf(calibrated.copy(value=49.0),calibrated.copy(dryRaw=null),calibrated.copy(raw=0),calibrated.copy(wetRaw=50000))) {
            assertFailsWith<IllegalArgumentException> { map(frame.copy(readings=frame.readings.dropLast(1)+bad)) }
        }
    }
    @Test fun `when config reuses URL then source and board scope never share cache or credentials`() {
        val simulator=SiteApiConfig("https://qa.invalid/","zone-1")
        val fixture=simulator.copy(source=MeasurementOrigin.FIXTURE,boardId=board)
        val hardware=fixture.copy(source=MeasurementOrigin.DEVICE)
        val other=hardware.copy(boardId="f".repeat(16))
        assertEquals("SIMULATOR:https://qa.invalid:zone-1",simulator.cacheKey)
        assertEquals("https://qa.invalid|zone-1",simulator.storageScope)
        assertEquals(4,listOf(simulator,fixture,hardware,other).map { it.cacheKey }.distinct().size)
        assertEquals(4,listOf(simulator,fixture,hardware,other).map { it.storageScope }.distinct().size)
        assertFailsWith<IllegalArgumentException> { SiteApiConfig("https://qa.invalid",source=MeasurementOrigin.DEVICE) }
    }
    @Test fun `when server has explicit device policy then USB episode is accepted even before first sample`() {
        val usb=SiteEventResponse("fixture-usb", "zone-1", device, "$device-usb",null,null,
            "usb_disconnected","active","2026-10-19T11:59:00Z","2026-10-19T11:59:30Z",null,
            at.toString(),null,"current",null,null,30,15)
        val result=map(frame.copy(eventsConfigured=true,events=listOf(usb),connection="waiting",lastReceivedAt=null,
            readings=frame.readings.map { it.copy(quality="waiting",value=null,measuredAt=null,raw=null) }))
        assertEquals(SiteConnectionStatus.WAITING,result.connectionStatus)
        assertTrue(result.eventsConfigured)
        assertEquals(GreenhouseEvent.USB_DISCONNECTED,result.serverEvents.single().rule)
        assertFailsWith<IllegalArgumentException> { map(frame.copy(events=listOf(usb))) }
    }
}
