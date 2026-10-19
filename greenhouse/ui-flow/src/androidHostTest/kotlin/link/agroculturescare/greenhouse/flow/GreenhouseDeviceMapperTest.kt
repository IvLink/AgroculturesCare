package link.agroculturescare.greenhouse.flow

import link.agroculturescare.greenhouse.model.*
import kotlin.test.*
import kotlin.time.Instant

internal class GreenhouseDeviceMapperTest {
    @Test fun `when USB episode is mapped then no unit value or threshold is fabricated`() {
        val at=Instant.parse("2026-10-19T12:00:00Z")
        val usb=ServerGreenhouseEvent("usb","zone-1","pico-test","pico-test-usb",null,null,
            GreenhouseEvent.USB_DISCONNECTED,ServerEventStatus.ACTIVE,at,at,null,at,null,
            ServerEventDataQuality.CURRENT,null,null,30,15)
        val snapshot=GreenhouseSnapshot(emptyList(),emptyList(),null,measurementOrigin=MeasurementOrigin.DEVICE,
            serverEvents=listOf(usb),connectionStatus=SiteConnectionStatus.DISCONNECTED,isPreviousMeasurement=true)
        val mapped=GreenhouseUiMapperImpl().map(snapshot)
        val event=mapped.serverEvents.single()
        assertNull(event.metric)
        assertEquals("",event.lastValue); assertEquals("",event.threshold); assertEquals("",event.recoveryThreshold)
        assertEquals(GreenhouseEvent.USB_DISCONNECTED,event.rule)
        assertEquals("30",event.activationSeconds); assertEquals("15",event.recoverySeconds)
        assertTrue(mapped.asPreviousMeasurements().serverEvents.isEmpty())
    }
    @Test fun `when previous fixture raw is mapped then calibration connection and identity remain explicit`() {
        val at=Instant.parse("2026-10-19T12:00:00Z")
        val frame=GreenhouseSnapshot(listOf(SensorReading(GreenhouseMetric.SOIL_MOISTURE,null,at,SensorStatus.UNCALIBRATED,raw=30000)),
            emptyList(),null,measurementOrigin=MeasurementOrigin.FIXTURE,isPreviousMeasurement=true,
            connectionStatus=SiteConnectionStatus.DISCONNECTED,eventsConfigured=false)
        val mapped=GreenhouseUiMapperImpl().map(frame)
        assertEquals("30000",mapped.readings.single().raw)
        assertNull(mapped.readings.single().value)
        assertEquals(SensorStatus.UNCALIBRATED,mapped.readings.single().status)
        assertTrue(mapped.isPreviousMeasurement)
        assertEquals(MeasurementOrigin.FIXTURE,mapped.measurementOrigin)
        assertEquals(SiteConnectionStatus.DISCONNECTED,mapped.connectionStatus)
        assertFalse(mapped.eventsConfigured)
        val previous=mapped.asPreviousMeasurements()
        assertEquals(mapped.readings,previous.readings)
        assertNull(previous.connectionStatus)
        assertNull(mapped.copy(connectionStatus=SiteConnectionStatus.CONNECTED).asPreviousMeasurements().connectionStatus)
    }
}
