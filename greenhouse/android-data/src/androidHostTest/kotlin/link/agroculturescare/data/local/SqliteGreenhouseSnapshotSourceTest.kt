package link.agroculturescare.data.local

import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import java.io.File
import kotlinx.coroutines.runBlocking
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.data.remote.GreenhouseSource
import link.agroculturescare.data.repository.GreenhouseRepository
import link.agroculturescare.data.repository.GreenhouseSnapshotRepository
import link.agroculturescare.domain.GreenhouseClockProvider
import link.agroculturescare.domain.GreenhouseSnapshotCacheKeyProvider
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
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@SQLiteMode(SQLiteMode.Mode.LEGACY)
internal class SqliteGreenhouseSnapshotSourceTest {
    @get:Rule val temporary = TemporaryFolder()
    private val now = Instant.parse("2026-10-12T12:00:00.123456789Z")
    private val key = "SIMULATOR:http://qa-site:8080:zone-1"
    private val snapshot = GreenhouseSnapshot(
        readings = listOf(
            SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 24.51, now, SensorStatus.CURRENT, "air-1", "pc-1", "zone-1"),
            SensorReading(GreenhouseMetric.SOIL_MOISTURE, 0.0, now - 1.hours, SensorStatus.STALE, "soil-1", "pc-1", "zone-1"),
            SensorReading(GreenhouseMetric.AIR_HUMIDITY, null, now, SensorStatus.ERROR, "humidity-1", "pc-1", "zone-1"),
            SensorReading(GreenhouseMetric.SOIL_TEMPERATURE, null, null, SensorStatus.NOT_INSTALLED),
        ),
        history = listOf(GreenhouseSample(GreenhouseMetric.SOIL_MOISTURE, now - 1.hours, 0.0),
            GreenhouseSample(GreenhouseMetric.AIR_HUMIDITY, now, null)),
        weather = WeatherOverview(now, 18.2, 59.3, listOf(WeatherForecast(now + 1.hours, 16.7, 0.6))),
        events = listOf(GreenhouseEvent.OVERHEAT), weatherFailure = WeatherFailure.NETWORK,
        measurementOrigin = MeasurementOrigin.SIMULATOR, zoneId = "zone-1", zoneName = "North bed",
        deviceId = "pc-1", deviceName = "QA PC",
    )
    private val sensorOnly = snapshot.copy(weather = null, weatherFailure = null, events = emptyList())

    @Test
    fun nanosNullZeroIdsStatusesMetadataAndHistorySurviveDiskCloseReopenWithoutWeatherOrEvents() = withDatabase { context, name, database ->
        SqliteGreenhouseSnapshotSource(database).store(key, snapshot)
        database.close()
        GreenhouseMeasurementsDatabase(context, name).use { reopened ->
            val actual = SqliteGreenhouseSnapshotSource(reopened).load(key)
            assertEquals(sensorOnly, actual)
            assertEquals("2026-10-12T12:00:00.123456789Z", actual!!.readings[0].measuredAt.toString())
            assertEquals(0.0, actual.readings[1].value)
            assertNull(actual.readings[2].value)
            assertNull(actual.readings[3].measuredAt)
            assertFalse(actual.isPreviousMeasurement, "Decode alone does not claim offline freshness or failure")
            assertNull(actual.telemetryFailure)
        }
    }

    @Test
    fun endpointZoneAndSqlMetacharactersAreIsolatedAndUnknownKeyHasNoFallback() = withDatabase { _, _, database ->
        val source = SqliteGreenhouseSnapshotSource(database)
        val otherUrl = key.replace("qa-site", "other-site")
        val otherZone = key.replace("zone-1", "zone-2")
        val urlSnapshot = snapshot.copy(deviceName = "Other endpoint")
        val zoneSnapshot = snapshot.copy(zoneId = "zone-2", zoneName = "Other bed")
        source.store(key, snapshot)
        source.store(otherUrl, urlSnapshot)
        source.store(otherZone, zoneSnapshot)
        val quotedKey = "SIMULATOR:http://host/' OR 1=1--:zone-1"
        source.store(quotedKey, snapshot.copy(deviceName = "Quoted URL"))
        assertEquals(sensorOnly, source.load(key))
        assertEquals(sensorOnly.copy(deviceName = "Other endpoint"), source.load(otherUrl))
        assertEquals(sensorOnly.copy(zoneId = "zone-2", zoneName = "Other bed"), source.load(otherZone))
        assertEquals(sensorOnly.copy(deviceName = "Quoted URL"), source.load(quotedKey))
        assertNull(source.load("' OR 1=1--"))
        assertNull(source.load("SIMULATOR:http://unseen:8080:zone-1"))
    }

    @Test
    fun replacementInstallsWholeFrameForOneKeyAndKeepsOtherKeysAfterReopen() = withDatabase { context, name, database ->
        val source = SqliteGreenhouseSnapshotSource(database)
        source.store(key, snapshot)
        source.store("other", snapshot)
        val replacement = sensorOnly.copy(
            readings = snapshot.readings.map { if (it.metric == GreenhouseMetric.AIR_TEMPERATURE) it.copy(value = 21.23) else it },
            history = emptyList(), deviceName = "Replacement PC",
        )
        source.store(key, replacement)
        database.close()
        GreenhouseMeasurementsDatabase(context, name).use { reopened ->
            val after = SqliteGreenhouseSnapshotSource(reopened)
            assertEquals(replacement, after.load(key))
            assertEquals(sensorOnly, after.load("other"))
            reopened.readableDatabase.rawQuery("SELECT COUNT(*) FROM latest_snapshots", null).use {
                assertTrue(it.moveToFirst()); assertEquals(2, it.getInt(0))
            }
        }
    }

    @Test
    fun previousOrFailedPayloadIsRejectedWithoutOverwritingLastSuccessfulSnapshot() = withDatabase { _, _, database ->
        val source = SqliteGreenhouseSnapshotSource(database)
        source.store(key, snapshot)
        assertFailsWith<IllegalArgumentException> { source.store(key, snapshot.copy(isPreviousMeasurement = true)) }
        assertFailsWith<IllegalArgumentException> { source.store(key, snapshot.copy(telemetryFailure = TelemetryFailure.CONNECTION)) }
        assertEquals(sensorOnly, source.load(key))
    }

    @Test
    fun nonFiniteEncodeFailureCannotReplaceExistingWholeFrame() = withDatabase { _, _, database ->
        val source = SqliteGreenhouseSnapshotSource(database)
        source.store(key, snapshot)
        assertFails { source.store(key, snapshot.copy(readings = snapshot.readings.map {
            if (it.metric == GreenhouseMetric.AIR_TEMPERATURE) it.copy(value = Double.NaN) else it
        })) }
        assertEquals(sensorOnly, source.load(key))
    }

    @Test
    fun incompatibleCorruptPayloadIsNeverReturnedAsUsableSnapshot() = withDatabase { _, _, database ->
        val source = SqliteGreenhouseSnapshotSource(database)
        val valid = GreenhouseSnapshotCodec.encode(snapshot)
        val corruptions = listOf(
            "not-json", "{}",
            JSONObject(valid).put("version", 2).toString(),
            JSONObject(valid).apply { getJSONArray("readings").getJSONObject(0).put("metric", "UNKNOWN") }.toString(),
            JSONObject(valid).apply { getJSONArray("readings").getJSONObject(0).put("metric", "SOIL_MOISTURE") }.toString(),
            JSONObject(valid).apply { getJSONArray("readings").getJSONObject(0).put("status", "UNKNOWN") }.toString(),
            JSONObject(valid).apply { getJSONArray("readings").getJSONObject(0).put("measured_at", "invalid-time") }.toString(),
            JSONObject(valid).apply { getJSONArray("readings").getJSONObject(0).put("value", JSONObject.NULL) }.toString(),
            JSONObject(valid).apply { getJSONArray("readings").getJSONObject(0).put("value", "NaN") }.toString(),
            JSONObject(valid).apply { getJSONArray("readings").getJSONObject(2).put("value", 44.2) }.toString(),
            JSONObject(valid).apply { getJSONArray("readings").getJSONObject(3).put("measured_at", now.toString()) }.toString(),
            JSONObject(valid).apply { getJSONArray("history").getJSONObject(0).put("measured_at", "invalid") }.toString(),
        )
        corruptions.forEach { payload ->
            rawPayload(database, payload)
            assertFails("Corrupt payload must fail closed: $payload") { source.load(key) }
        }
    }

    @Test
    fun actualCorruptDiskReadPreservesOriginalNetworkFailureInsteadOfCacheException() = withDatabase { _, _, database ->
        rawPayload(database, "{\"version\":1}")
        val failure = BusinessException.BlockingException(null, key = ErrorKeys.CONNECTION)
        val resolved = mutableListOf<Throwable>()
        val loader = LoadGreenhouseUseCase(
            GreenhouseRepository(object : GreenhouseSource {
                override suspend fun load(scenario: GreenhouseScenario, period: GreenhouseHistoryPeriod): GreenhouseSnapshot = throw failure
            }), GreenhouseClockProvider { now }, EmptyCoroutineContext,
            object : ExceptionsResolver {
                override fun resolveException(exception: Throwable): BusinessException {
                    resolved += exception
                    return exception as BusinessException
                }
            }, snapshotRepository = GreenhouseSnapshotRepository(SqliteGreenhouseSnapshotSource(database)),
            snapshotKeyProvider = GreenhouseSnapshotCacheKeyProvider { key },
        )
        assertSame(failure, loader.execute(LoadGreenhouseParams(GreenhouseScenario.NORMAL)).exceptionOrNull())
        assertEquals<List<Throwable>>(listOf(failure), resolved)
        database.readableDatabase.rawQuery("SELECT payload FROM latest_snapshots WHERE cache_key = ?", arrayOf(key)).use {
            assertTrue(it.moveToFirst()); assertEquals("{\"version\":1}", it.getString(0))
        }
    }

    @Test
    fun realLoaderPersistsSuccessfulTelemetryAndNewColdLoaderRestoresItAfterDiskReopenWithoutOverwrite() = withDatabase { context, name, database ->
        var offline = false
        val failure = BusinessException.BlockingException(null, key = ErrorKeys.TIMEOUT)
        val repository = GreenhouseRepository(object : GreenhouseSource {
            override suspend fun load(scenario: GreenhouseScenario, period: GreenhouseHistoryPeriod): GreenhouseSnapshot {
                if (offline) throw failure
                return snapshot
            }
        })
        val resolver = object : ExceptionsResolver {
            override fun resolveException(exception: Throwable) = exception as BusinessException
        }
        val warm = LoadGreenhouseUseCase(repository, GreenhouseClockProvider { now }, EmptyCoroutineContext, resolver,
            snapshotRepository = GreenhouseSnapshotRepository(SqliteGreenhouseSnapshotSource(database)),
            snapshotKeyProvider = GreenhouseSnapshotCacheKeyProvider { key })
        assertEquals(snapshot.copy(events = emptyList(), historyWindowEnd = now), warm.execute(LoadGreenhouseParams(GreenhouseScenario.NORMAL)).getOrThrow())
        database.close()
        offline = true
        GreenhouseMeasurementsDatabase(context, name).use { reopened ->
            val source = SqliteGreenhouseSnapshotSource(reopened)
            val cold = LoadGreenhouseUseCase(repository, GreenhouseClockProvider { now }, EmptyCoroutineContext, resolver,
                snapshotRepository = GreenhouseSnapshotRepository(source), snapshotKeyProvider = GreenhouseSnapshotCacheKeyProvider { key })
            val expected = sensorOnly.copy(
                readings = listOf(sensorOnly.readings[0].copy(status = SensorStatus.STALE), sensorOnly.readings[1],
                    sensorOnly.readings[2], sensorOnly.readings[3]),
                isPreviousMeasurement = true, telemetryFailure = TelemetryFailure.TIMEOUT,
            )
            assertEquals(expected.copy(historyWindowEnd = now), cold.execute(LoadGreenhouseParams(GreenhouseScenario.NORMAL)).getOrThrow())
            assertEquals(expected.copy(historyWindowEnd = now), cold.execute(LoadGreenhouseParams(GreenhouseScenario.NORMAL)).getOrThrow(), "Repeated failure must not freshen saved timestamps")
            assertEquals(sensorOnly, source.load(key), "Offline results must not overwrite the successful durable frame")
            val otherEndpoint = LoadGreenhouseUseCase(repository, GreenhouseClockProvider { now }, EmptyCoroutineContext, resolver,
                snapshotRepository = GreenhouseSnapshotRepository(source),
                snapshotKeyProvider = GreenhouseSnapshotCacheKeyProvider { key.replace("qa-site", "unseen-site") })
            assertSame(failure, otherEndpoint.execute(LoadGreenhouseParams(GreenhouseScenario.NORMAL)).exceptionOrNull())
        }
    }

    @Test
    fun versionOneUpgradePreservesExistingMeasurementsAndAddsUsableSnapshotTableWithoutDestructiveMigration() = withDatabase { context, name, database ->
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
            old.execSQL("""CREATE TABLE measurements (
                origin TEXT NOT NULL, scenario TEXT NOT NULL, metric TEXT NOT NULL,
                measured_at INTEGER NOT NULL, value REAL,
                PRIMARY KEY(origin, scenario, metric, measured_at))""")
            old.execSQL("CREATE INDEX measurements_time ON measurements(measured_at)")
            old.execSQL("INSERT INTO measurements VALUES (?, ?, ?, ?, ?)",
                arrayOf<Any?>("SIMULATOR", "NORMAL", "SOIL_MOISTURE", now.toEpochMilliseconds(), 0.0))
            old.execSQL("INSERT INTO measurements VALUES (?, ?, ?, ?, ?)",
                arrayOf<Any?>("DEMO", "STALE", "AIR_HUMIDITY", now.toEpochMilliseconds(), null))
            old.version = 1
        }
        assertEquals(2, database.writableDatabase.version)
        database.readableDatabase.rawQuery("SELECT origin, scenario, metric, measured_at, value FROM measurements ORDER BY origin", null).use {
            assertEquals(2, it.count)
            assertTrue(it.moveToFirst())
            assertEquals("DEMO", it.getString(0)); assertEquals("STALE", it.getString(1))
            assertEquals("AIR_HUMIDITY", it.getString(2)); assertEquals(now.toEpochMilliseconds(), it.getLong(3)); assertTrue(it.isNull(4))
            assertTrue(it.moveToNext())
            assertEquals("SIMULATOR", it.getString(0)); assertEquals("NORMAL", it.getString(1))
            assertEquals("SOIL_MOISTURE", it.getString(2)); assertEquals(now.toEpochMilliseconds(), it.getLong(3)); assertEquals(0.0, it.getDouble(4))
        }
        val source = SqliteGreenhouseSnapshotSource(database)
        assertNull(source.load(key))
        source.store(key, snapshot)
        database.close()
        GreenhouseMeasurementsDatabase(context, name).use { reopened ->
            assertEquals(sensorOnly, SqliteGreenhouseSnapshotSource(reopened).load(key))
            reopened.readableDatabase.rawQuery("SELECT COUNT(*) FROM measurements", null).use {
                assertTrue(it.moveToFirst()); assertEquals(2, it.getInt(0))
            }
        }
    }

    private fun rawPayload(database: GreenhouseMeasurementsDatabase, payload: String) {
        val values = ContentValues().apply { put("cache_key", key); put("payload", payload) }
        assertTrue(database.writableDatabase.insertWithOnConflict("latest_snapshots", null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
    }

    private fun withDatabase(block: suspend (Context, String, GreenhouseMeasurementsDatabase) -> Unit) = runBlocking {
        val context = ShortDatabaseContext(RuntimeEnvironment.getApplication(), temporary.root)
        val name = "snapshot.db"
        val database = GreenhouseMeasurementsDatabase(context, name)
        try { block(context, name, database) }
        finally { database.close(); context.deleteDatabase(name) }
    }

    private class ShortDatabaseContext(base: Context, private val directory: File) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getDatabasePath(name: String): File = File(directory, name)
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase =
            SQLiteDatabase.openDatabase(getDatabasePath(name).absolutePath, factory, SQLiteDatabase.CREATE_IF_NECESSARY)
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?, errorHandler: DatabaseErrorHandler?): SQLiteDatabase =
            SQLiteDatabase.openDatabase(getDatabasePath(name).absolutePath, factory, SQLiteDatabase.CREATE_IF_NECESSARY, errorHandler)
        override fun deleteDatabase(name: String): Boolean = SQLiteDatabase.deleteDatabase(getDatabasePath(name))
    }
}
