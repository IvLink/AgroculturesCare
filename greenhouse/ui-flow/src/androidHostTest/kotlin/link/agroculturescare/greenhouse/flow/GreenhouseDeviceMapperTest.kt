package link.agroculturescare.greenhouse.flow

import link.agroculturescare.greenhouse.model.*
import kotlin.test.*
import kotlin.time.Instant

internal class GreenhouseDeviceMapperTest {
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
