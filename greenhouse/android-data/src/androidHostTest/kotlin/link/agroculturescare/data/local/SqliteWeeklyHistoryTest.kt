package link.agroculturescare.data.local

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import java.io.File
import kotlinx.coroutines.runBlocking
import link.agroculturescare.core.error.*
import link.agroculturescare.data.remote.GreenhouseSource
import link.agroculturescare.data.repository.*
import link.agroculturescare.domain.*
import link.agroculturescare.domain.usecase.LoadGreenhouseUseCase
import link.agroculturescare.greenhouse.model.*
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.*
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[33])
@SQLiteMode(SQLiteMode.Mode.LEGACY)
internal class SqliteWeeklyHistoryTest {
    @get:Rule val temporary=TemporaryFolder()
    private val now=Instant.parse("2026-10-15T12:17:43Z")
    private val key="http://weekly-site:8080|zone-1"
    private val requests=mutableListOf<GreenhouseHistoryPeriod>()
    private var remote:GreenhouseSnapshot?=null
    private fun sample(at:Instant,value:Double?,metric:GreenhouseMetric=GreenhouseMetric.AIR_TEMPERATURE)=GreenhouseSample(metric,at,value)
    private fun frame(history:List<GreenhouseSample>)=GreenhouseSnapshot(
        readings=GreenhouseMetric.entries.map { if(it==GreenhouseMetric.SOIL_MOISTURE) SensorReading(it,0.0,now,SensorStatus.CURRENT)
            else SensorReading(it,null,null,SensorStatus.NOT_INSTALLED) },
        history=history,weather=null,measurementOrigin=MeasurementOrigin.SIMULATOR,zoneId="zone-1",zoneName="Weekly bed",deviceId="pc-1",deviceName="Weekly PC")
    private fun loader(database:GreenhouseMeasurementsDatabase)=LoadGreenhouseUseCase(
        GreenhouseRepository(object:GreenhouseSource {
            override suspend fun load(scenario:GreenhouseScenario,period:GreenhouseHistoryPeriod):GreenhouseSnapshot { requests+=period;return remote?:throw BusinessException.BlockingException(null,key=ErrorKeys.CONNECTION) }
        }),GreenhouseClockProvider{now},EmptyCoroutineContext,DefaultExceptionsResolver(),
        historyRepository=GreenhouseHistoryRepository(SqliteGreenhouseHistorySource(database)),
        snapshotRepository=GreenhouseSnapshotRepository(SqliteGreenhouseSnapshotSource(database)),snapshotKeyProvider=GreenhouseSnapshotCacheKeyProvider{key})

    @Test
    fun weekThenDayThenOfflineWeekPreservesSingleArchiveAcrossDatabaseReopens()=runBlocking {
        val context=ShortDatabaseContext(RuntimeEnvironment.getApplication(),temporary.root)
        val name="weekly.db"
        val old=sample(now-144.hours,6.0)
        val missing=sample(now-2.hours,null,GreenhouseMetric.AIR_HUMIDITY)
        val early=sample(now-16.minutes,40.0)
        val zero=sample(now-3.minutes,0.0)
        val current=sample(now,0.0,GreenhouseMetric.SOIL_MOISTURE)
        val changed=sample(now-1.minutes,24.0)
        val archive=listOf(old,missing,early,zero,changed,current)
        try {
            remote=frame(listOf(old,missing,early,zero))
            GreenhouseMeasurementsDatabase(context,name).use { database ->
                val result=loader(database).execute(LoadGreenhouseParams(GreenhouseScenario.NORMAL,GreenhouseHistoryPeriod.WEEK)).getOrThrow()
                assertEquals(listOf(old,missing,zero,current),result.history)
                assertEquals(GreenhouseHistoryPeriod.WEEK,result.historyPeriod)
                assertEquals(now,result.historyWindowEnd)
            }
            GreenhouseMeasurementsDatabase(context,name).use { database ->
                val snapshots=SqliteGreenhouseSnapshotSource(database)
                val original=snapshots.load(key)!!
                assertEquals(listOf(old,missing,early,zero,current),original.history)
                assertEquals(GreenhouseHistoryPeriod.DAY,original.historyPeriod)
                assertNull(original.historyWindowEnd,"Codec v1 does not persist display selection")
                remote=frame(listOf(changed))
                val day=loader(database).execute(LoadGreenhouseParams(GreenhouseScenario.NORMAL)).getOrThrow()
                assertEquals(listOf(missing,early,zero,changed,current),day.history)
                assertEquals(GreenhouseHistoryPeriod.DAY,day.historyPeriod)
                assertEquals(archive,snapshots.load(key)!!.history)
            }
            remote=null
            GreenhouseMeasurementsDatabase(context,name).use { database ->
                val result=loader(database).execute(LoadGreenhouseParams(GreenhouseScenario.NORMAL,GreenhouseHistoryPeriod.WEEK)).getOrThrow()
                assertEquals(frame(listOf(old,missing,changed,current)).copy(readings=frame(emptyList()).readings.map {
                    if(it.status==SensorStatus.CURRENT)it.copy(status=SensorStatus.STALE) else it },isPreviousMeasurement=true,
                    telemetryFailure=TelemetryFailure.CONNECTION,historyPeriod=GreenhouseHistoryPeriod.WEEK,historyWindowEnd=now),result)
                assertEquals(archive,SqliteGreenhouseHistorySource(database).storeAndRead(StoreSensorHistoryParams(MeasurementOrigin.SIMULATOR,GreenhouseScenario.NORMAL,
                    emptyList(),now-168.hours,now,key)))
                assertEquals(frame(archive),SqliteGreenhouseSnapshotSource(database).load(key))
                assertNull(SqliteGreenhouseSnapshotSource(database).load("$key-other-zone"))
                database.readableDatabase.rawQuery("SELECT payload FROM latest_snapshots",null).use {
                    assertEquals(1,it.count);assertTrue(it.moveToFirst());assertEquals(1,JSONObject(it.getString(0)).getInt("version"))
                }
            }
            assertEquals(listOf(GreenhouseHistoryPeriod.WEEK,GreenhouseHistoryPeriod.DAY,GreenhouseHistoryPeriod.WEEK),requests)
        } finally { context.deleteDatabase(name) }
    }
    private class ShortDatabaseContext(base:Context,private val directory:File):ContextWrapper(base) {
        override fun getApplicationContext():Context=this
        override fun getDatabasePath(name:String):File=File(directory,name)
        override fun openOrCreateDatabase(name:String,mode:Int,factory:SQLiteDatabase.CursorFactory?):SQLiteDatabase=
            SQLiteDatabase.openDatabase(getDatabasePath(name).absolutePath,factory,SQLiteDatabase.CREATE_IF_NECESSARY)
        override fun openOrCreateDatabase(name:String,mode:Int,factory:SQLiteDatabase.CursorFactory?,errorHandler:DatabaseErrorHandler?):SQLiteDatabase=
            SQLiteDatabase.openDatabase(getDatabasePath(name).absolutePath,factory,SQLiteDatabase.CREATE_IF_NECESSARY,errorHandler)
        override fun deleteDatabase(name:String):Boolean=SQLiteDatabase.deleteDatabase(getDatabasePath(name))
    }
}
