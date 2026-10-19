package link.agroculturescare.domain.usecase

import kotlinx.coroutines.test.runTest
import link.agroculturescare.core.error.*
import link.agroculturescare.data.local.GreenhouseSnapshotSource
import link.agroculturescare.data.remote.GreenhouseSource
import link.agroculturescare.data.repository.*
import link.agroculturescare.domain.*
import link.agroculturescare.greenhouse.model.*
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.*
import kotlin.time.Instant

internal class LoadGreenhouseDeviceUseCaseTest {
    private val at=Instant.parse("2026-10-19T12:00:00Z")
    private val readings=GreenhouseMetric.entries.map {
        if (it==GreenhouseMetric.SOIL_MOISTURE) SensorReading(it,null,at,SensorStatus.UNCALIBRATED,raw=30000)
        else SensorReading(it,21.5,at,SensorStatus.CURRENT)
    }
    private var frame=GreenhouseSnapshot(readings,readings.mapNotNull { r -> r.value?.let { GreenhouseSample(r.metric,at,it) } },
        null,measurementOrigin=MeasurementOrigin.FIXTURE,connectionStatus=SiteConnectionStatus.CONNECTED,eventsConfigured=false)
    private var failure: Exception?=null
    private var cached: GreenhouseSnapshot?=null
    private var stores=0
    private val source=object:GreenhouseSource {
        override suspend fun load(scenario:GreenhouseScenario,period:GreenhouseHistoryPeriod):GreenhouseSnapshot {
            failure?.let { throw it }; return frame
        }
    }
    private val local=object:GreenhouseSnapshotSource {
        override suspend fun load(key:String)=cached
        override suspend fun store(key:String,snapshot:GreenhouseSnapshot) { cached=snapshot; stores++ }
    }
    private val useCase=LoadGreenhouseUseCase(GreenhouseRepository(source),GreenhouseClockProvider{at},EmptyCoroutineContext,
        DefaultExceptionsResolver(),snapshotRepository=GreenhouseSnapshotRepository(local),snapshotKeyProvider=GreenhouseSnapshotCacheKeyProvider{"fixture-only"})
    private val params=LoadGreenhouseParams(GreenhouseScenario.NORMAL,GreenhouseHistoryPeriod.DAY)

    @Test fun `when waiting without cache then no fabricated values or empty snapshot overwrite occurs`()=runTest {
        frame=frame.copy(readings=readings.map { it.copy(value=null,measuredAt=null,status=SensorStatus.WAITING,raw=null) },
            history=emptyList(),connectionStatus=SiteConnectionStatus.WAITING)
        val result=useCase.execute(params).getOrThrow()
        assertEquals(SiteConnectionStatus.WAITING,result.connectionStatus)
        assertTrue(result.readings.all { it.value==null && it.measuredAt==null })
        assertEquals(0,stores); assertNull(cached)
    }
    @Test fun `when waiting server confirms USB alarm then fresh episode survives independently of cached readings`()=runTest {
        val usb=ServerGreenhouseEvent("usb-id","zone-1","pico-test","pico-test-usb",null,null,
            GreenhouseEvent.USB_DISCONNECTED,ServerEventStatus.ACTIVE,at,at,null,at,null,
            ServerEventDataQuality.CURRENT,null,null,30,15)
        frame=frame.copy(readings=readings.map { it.copy(value=null,measuredAt=null,status=SensorStatus.WAITING,raw=null) },
            history=emptyList(),connectionStatus=SiteConnectionStatus.WAITING,eventsConfigured=true,serverEvents=listOf(usb))
        val result=useCase.execute(params).getOrThrow()
        assertEquals(listOf(usb),result.serverEvents)
        assertTrue(result.eventsConfigured)
        assertEquals(SiteConnectionStatus.WAITING,result.connectionStatus)
        assertEquals(0,stores)
    }
    @Test fun `when waiting after real frame then prior values raw and history survive without a cache write`()=runTest {
        useCase.execute(params).getOrThrow()
        val before=cached
        frame=frame.copy(readings=readings.map { it.copy(value=null,measuredAt=null,status=SensorStatus.WAITING,raw=null) },
            history=emptyList(),connectionStatus=SiteConnectionStatus.WAITING)
        val result=useCase.execute(params.copy(historyPeriod=GreenhouseHistoryPeriod.WEEK)).getOrThrow()
        assertEquals(SiteConnectionStatus.WAITING,result.connectionStatus)
        assertTrue(result.isPreviousMeasurement)
        assertEquals(30000,result.readings.last().raw)
        assertTrue(result.readings.all { it.measuredAt==at })
        assertEquals(before,cached); assertEquals(1,stores)
    }
    @Test fun `when server fails after raw frame then cache survives but old connected status is never restored`()=runTest {
        useCase.execute(params).getOrThrow()
        val before=cached
        failure=BusinessException.WarningException(null,key=ErrorKeys.CONNECTION)
        val result=useCase.execute(params).getOrThrow()
        assertTrue(result.isPreviousMeasurement)
        assertNull(result.connectionStatus)
        assertEquals(TelemetryFailure.CONNECTION,result.telemetryFailure)
        assertEquals(30000,result.readings.last().raw)
        assertNull(result.readings.last().value)
        assertEquals(SensorStatus.UNCALIBRATED,result.readings.last().status)
        assertEquals(before,cached); assertEquals(1,stores)
    }
}
