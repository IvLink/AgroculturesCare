package link.agroculturescare.data.local

import link.agroculturescare.greenhouse.model.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.json.JSONObject
import kotlin.test.*
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[33])
internal class GreenhouseDeviceCodecTest {
    private val at=Instant.parse("2026-10-19T12:00:00Z")
    private val frame=GreenhouseSnapshot(GreenhouseMetric.entries.map {
        if (it==GreenhouseMetric.SOIL_MOISTURE) SensorReading(it,null,at,SensorStatus.UNCALIBRATED,raw=30000)
        else SensorReading(it,0.0,at,SensorStatus.CURRENT)
    },listOf(GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE,at,0.0)),null,
        measurementOrigin=MeasurementOrigin.FIXTURE,eventsConfigured=false)
    @Test fun `when fixture raw persists then reopen preserves null zero timestamp and no alarm configuration`() {
        assertEquals(frame,GreenhouseSnapshotCodec.decode(GreenhouseSnapshotCodec.encode(frame)))
    }
    @Test fun `when raw cache is malformed then it cannot invent a percentage or truncate fractional counts`() {
        for (value in listOf(-1,65536,0.5,"not-a-count")) {
            val root=JSONObject(GreenhouseSnapshotCodec.encode(frame))
            root.getJSONArray("readings").getJSONObject(3).put("raw",value)
            assertFails { GreenhouseSnapshotCodec.decode(root.toString()) }
        }
    }
}
