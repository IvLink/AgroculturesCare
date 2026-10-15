package link.agroculturescare.domain.usecase

import kotlinx.coroutines.test.runTest
import link.agroculturescare.core.error.*
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.data.local.*
import link.agroculturescare.data.remote.GreenhouseSource
import link.agroculturescare.data.repository.*
import link.agroculturescare.domain.*
import link.agroculturescare.greenhouse.model.*
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.*
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Instant

internal class LoadGreenhouseWeeklyHistoryTest {
    private val now=Instant.parse("2026-10-15T12:17:43Z")
    private val key="http://weekly-site:8080|zone-1"
    private val failure=BusinessException.BlockingException(null,key=ErrorKeys.CONNECTION)
    private var remote: GreenhouseSnapshot?=null
    private var cached: GreenhouseSnapshot?=null
    private val requests=mutableListOf<Pair<GreenhouseScenario,GreenhouseHistoryPeriod>>()
    private val reads=mutableListOf<String>()
    private val writes=mutableListOf<Pair<String,GreenhouseSnapshot>>()
    private val snapshots=GreenhouseSnapshotRepository(object:GreenhouseSnapshotSource {
        override suspend fun load(key:String):GreenhouseSnapshot? { reads+=key; return cached }
        override suspend fun store(key:String,snapshot:GreenhouseSnapshot) { writes+=key to snapshot; cached=snapshot }
    })
    private fun sample(at:Instant,value:Double?,metric:GreenhouseMetric=GreenhouseMetric.AIR_TEMPERATURE)=GreenhouseSample(metric,at,value)
    private fun frame(samples:List<GreenhouseSample>)=GreenhouseSnapshot(emptyList(),samples,null,measurementOrigin=MeasurementOrigin.SIMULATOR)
    private fun loader(history:GreenhouseHistoryRepository?=null,weather:UseCase<Unit,WeatherOverview>?=null)=LoadGreenhouseUseCase(
        GreenhouseRepository(object:GreenhouseSource {
            override suspend fun load(scenario:GreenhouseScenario,period:GreenhouseHistoryPeriod):GreenhouseSnapshot {
                requests+=scenario to period; return remote?:throw failure
            }
        }),GreenhouseClockProvider{now},EmptyCoroutineContext,DefaultExceptionsResolver(),
        weather=weather,historyRepository=history,snapshotRepository=snapshots,snapshotKeyProvider=GreenhouseSnapshotCacheKeyProvider{key})

    @Test
    fun `when week requested then exact params and latest real endpoints survive without averages or invented current sample`()=runTest {
        val boundary=sample(now-168.hours,10.0,GreenhouseMetric.SOIL_TEMPERATURE)
        val old=sample(now-144.hours,7.0,GreenhouseMetric.SOIL_MOISTURE)
        val early=sample(now-16.minutes,40.0)
        val zero=sample(now-3.minutes,0.0)
        val missing=sample(now-2.minutes,null,GreenhouseMetric.AIR_HUMIDITY)
        val input=frame(listOf(sample(now+1.nanoseconds,99.0),missing,early,zero,old,boundary,sample(now-168.hours-1.nanoseconds,88.0)))
            .copy(readings=listOf(SensorReading(GreenhouseMetric.SOIL_TEMPERATURE,99.0,now,SensorStatus.CURRENT)))
        remote=input
        val result=loader().execute(LoadGreenhouseParams(GreenhouseScenario.HOT_AND_DRY,GreenhouseHistoryPeriod.WEEK)).getOrThrow()
        assertEquals(input.copy(history=listOf(boundary,old,zero,missing),historyPeriod=GreenhouseHistoryPeriod.WEEK,historyWindowEnd=now),result)
        assertEquals(listOf(GreenhouseScenario.HOT_AND_DRY to GreenhouseHistoryPeriod.WEEK),requests)
        assertEquals(listOf(key to input.copy(history=listOf(boundary,old,early,zero,missing),historyPeriod=GreenhouseHistoryPeriod.WEEK,historyWindowEnd=now)),writes)
        assertEquals(emptyList(),reads)
    }
    @Test
    fun `when default day requested then six day sample is archived under same key but not displayed`()=runTest {
        val old=sample(now-144.hours,6.0)
        val recent=sample(now-2.hours,22.0)
        remote=frame(listOf(old,recent))
        val historyRequests=mutableListOf<StoreSensorHistoryParams>()
        val history=GreenhouseHistoryRepository(GreenhouseHistorySource{historyRequests+=it;it.samples})
        assertEquals(frame(listOf(recent)).copy(historyWindowEnd=now),loader(history).execute(LoadGreenhouseParams(GreenhouseScenario.NORMAL)).getOrThrow())
        assertEquals(listOf(StoreSensorHistoryParams(MeasurementOrigin.SIMULATOR,GreenhouseScenario.NORMAL,listOf(old,recent),now-168.hours,now,key)),historyRequests)
        assertEquals(listOf(key to frame(listOf(old,recent)).copy(historyWindowEnd=now)),writes)
        assertEquals(listOf(GreenhouseScenario.NORMAL to GreenhouseHistoryPeriod.DAY),requests)
    }
    @Test
    fun `when old day cache restores as week then only actual partial history and original stale timestamps return`()=runTest {
        val at=now-6.hours
        val input=frame(listOf(sample(at,0.0))).copy(readings=listOf(SensorReading(GreenhouseMetric.AIR_TEMPERATURE,21.0,at,SensorStatus.CURRENT)),
            weather=WeatherOverview(at,18.0,60.0,emptyList()),events=listOf(GreenhouseEvent.OVERHEAT))
        cached=input
        val weather=object:UseCase<Unit,WeatherOverview> { override suspend fun execute(param:Unit):Result<WeatherOverview> = error("No offline weather") }
        val history=GreenhouseHistoryRepository(GreenhouseHistorySource{error("No offline archive rewrite")})
        val result=loader(history,weather).execute(LoadGreenhouseParams(GreenhouseScenario.NORMAL,GreenhouseHistoryPeriod.WEEK)).getOrThrow()
        assertEquals(input.copy(readings=listOf(input.readings.single().copy(status=SensorStatus.STALE)),weather=null,events=emptyList(),isPreviousMeasurement=true,
            telemetryFailure=TelemetryFailure.CONNECTION,historyPeriod=GreenhouseHistoryPeriod.WEEK,historyWindowEnd=now),result)
        assertEquals(listOf(key),reads)
        assertEquals(emptyList(),writes)
        assertEquals(input,cached)
    }
}
