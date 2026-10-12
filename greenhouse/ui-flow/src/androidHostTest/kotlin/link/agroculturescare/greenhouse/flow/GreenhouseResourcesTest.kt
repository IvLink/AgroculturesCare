package link.agroculturescare.greenhouse.flow

import link.agroculturescare.greenhouse.model.MeasurementOrigin
import link.agroculturescare.greenhouse.resources.*
import kotlin.test.*

internal class GreenhouseResourcesTest {
    private val resources = GreenhouseResources()

    @Test
    fun `when origin is simulator then history and event labels cannot imply local demo samples`() {
        assertEquals(Res.string.greenhouse_history_server, resources.history(MeasurementOrigin.SIMULATOR))
        assertEquals(Res.string.greenhouse_history_server_hint, resources.historyHint(MeasurementOrigin.SIMULATOR))
        assertEquals(Res.string.greenhouse_events_server, resources.events(MeasurementOrigin.SIMULATOR))
        assertEquals(Res.string.greenhouse_history, resources.history(MeasurementOrigin.DEMO))
        assertEquals(Res.string.greenhouse_history_hint, resources.historyHint(MeasurementOrigin.DEMO))
        assertEquals(Res.string.greenhouse_events, resources.events(MeasurementOrigin.DEMO))
        assertNotEquals(resources.history(MeasurementOrigin.SIMULATOR), resources.history(MeasurementOrigin.DEMO))
    }

    @Test
    fun `when mandatory site loading fails then each classified error has specific non-demo copy`() {
        assertEquals(Res.string.greenhouse_site_connection_error, resources.error(GreenhouseUIError.CONNECTION_FAILED, MeasurementOrigin.SIMULATOR))
        assertEquals(Res.string.greenhouse_site_timeout, resources.error(GreenhouseUIError.TIMEOUT, MeasurementOrigin.SIMULATOR))
        assertEquals(Res.string.greenhouse_site_service_error, resources.error(GreenhouseUIError.SERVER_FAILED, MeasurementOrigin.SIMULATOR))
        assertEquals(Res.string.greenhouse_site_invalid_response, resources.error(GreenhouseUIError.INVALID_RESPONSE, MeasurementOrigin.SIMULATOR))
        assertEquals(Res.string.greenhouse_site_load_error, resources.error(GreenhouseUIError.LOAD_FAILED, MeasurementOrigin.SIMULATOR))
        assertEquals(Res.string.greenhouse_load_error, resources.error(GreenhouseUIError.LOAD_FAILED, MeasurementOrigin.DEMO))
    }

    @Test
    fun `when measurements are retained then banner cards history and events have explicit previous-measurement copy`() {
        assertEquals(Res.string.greenhouse_previous, resources.previous)
        assertEquals(Res.string.greenhouse_previous_reading, resources.previousReading)
        assertEquals(Res.string.greenhouse_previous_hint, resources.previousHint)
        assertEquals(Res.string.greenhouse_previous_history, resources.previousHistory)
        assertEquals(Res.string.greenhouse_previous_events, resources.previousEvents)
        assertNotEquals(resources.previousReading, resources.status(link.agroculturescare.greenhouse.model.SensorStatus.CURRENT))
    }
}
