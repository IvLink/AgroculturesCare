package link.agroculturescare.data.local

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import java.io.File
import kotlinx.coroutines.runBlocking
import link.agroculturescare.greenhouse.model.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@SQLiteMode(SQLiteMode.Mode.LEGACY)
internal class SqliteGreenhouseHistorySourceTest {
    @get:Rule val temporary = TemporaryFolder()
    private val now = Instant.parse("2026-10-09T12:00:00Z")
    private val since = now - 24.hours
    private fun sample(time: Instant, value: Double?, metric: GreenhouseMetric = GreenhouseMetric.AIR_TEMPERATURE) = GreenhouseSample(metric, time, value)
    private fun params(samples: List<GreenhouseSample> = emptyList(), origin: MeasurementOrigin = MeasurementOrigin.DEMO,
        scenario: GreenhouseScenario = GreenhouseScenario.NORMAL, lower: Instant = since, upper: Instant = now,
        sourceKey: String? = null) = StoreSensorHistoryParams(origin, scenario, samples, lower, upper, sourceKey)

    @Test
    fun persistenceSurvivesClosingAndReopeningActualDatabase() = withDatabase { context, name, database ->
        val readings = listOf(sample(now - 1.hours, 21.7), sample(now, null, GreenhouseMetric.SOIL_MOISTURE))
        assertEquals(readings, SqliteGreenhouseHistorySource(database).storeAndRead(params(readings)))
        database.close()
        GreenhouseMeasurementsDatabase(context, name).use { reopened ->
            assertEquals(readings, SqliteGreenhouseHistorySource(reopened).storeAndRead(params()))
        }
    }

    @Test
    fun inclusiveWindowKeepsExact24hourBoundaryAndPhysicallyPrunesOlderRows() = withDatabase { _, _, database ->
        val source = SqliteGreenhouseHistorySource(database)
        val old = sample(since - 1.milliseconds, 11.1)
        val lower = sample(since, 12.2)
        val upper = sample(now, 13.3)
        source.storeAndRead(params(listOf(old, lower, upper), lower = now - 48.hours))
        assertEquals(listOf(lower, upper), source.storeAndRead(params()))
        // Widening the query proves expiration was a DELETE, not just a read filter.
        assertEquals(listOf(lower, upper), source.storeAndRead(params(lower = now - 48.hours)))
    }

    @Test
    fun outOfWindowIncomingPointsAreNeverInserted() = withDatabase { _, _, database ->
        val source = SqliteGreenhouseHistorySource(database)
        val valid = sample(now, 24.5)
        source.storeAndRead(params(listOf(sample(since - 1.milliseconds, 99.0), valid, sample(now + 1.milliseconds, 88.0))))
        assertEquals(listOf(valid), source.storeAndRead(params(lower = now - 48.hours, upper = now + 1.hours)))
    }

    @Test
    fun repeatedPrimaryKeyIsIdempotentAndLatestCorrectionReplacesValue() = withDatabase { _, _, database ->
        val source = SqliteGreenhouseHistorySource(database)
        val point = sample(now, 24.5)
        source.storeAndRead(params(listOf(point, point)))
        assertEquals(listOf(point), source.storeAndRead(params(listOf(point))))
        val corrected = point.copy(value = 25.6)
        assertEquals(listOf(corrected), source.storeAndRead(params(listOf(corrected))))
    }

    @Test
    fun missingAndZeroValuesRemainDistinctAndSameTimeDifferentMetricsAreNotDeduplicated() = withDatabase { _, _, database ->
        val expected = listOf(sample(now, null, GreenhouseMetric.AIR_HUMIDITY), sample(now, 0.0), sample(now, 17.4, GreenhouseMetric.SOIL_TEMPERATURE))
        val actual = SqliteGreenhouseHistorySource(database).storeAndRead(params(expected.reversed()))
        assertEquals(expected, actual)
        assertNull(actual[0].value)
        assertEquals(0.0, actual[1].value!!, 0.0)
    }

    @Test
    fun demoScenariosAndDeviceOriginNeverLeakIntoEachOther() = withDatabase { _, _, database ->
        val source = SqliteGreenhouseHistorySource(database)
        val normal = sample(now, 21.1); val hot = sample(now, 35.2); val device = sample(now, 18.3)
        source.storeAndRead(params(listOf(normal)))
        source.storeAndRead(params(listOf(hot), scenario = GreenhouseScenario.HOT_AND_DRY))
        source.storeAndRead(params(listOf(device), origin = MeasurementOrigin.DEVICE))
        assertEquals(listOf(normal), source.storeAndRead(params()))
        assertEquals(listOf(hot), source.storeAndRead(params(scenario = GreenhouseScenario.HOT_AND_DRY)))
        assertEquals(emptyList<GreenhouseSample>(), source.storeAndRead(params(scenario = GreenhouseScenario.STALE)))
        assertEquals(listOf(device), source.storeAndRead(params(origin = MeasurementOrigin.DEVICE)))
    }

    @Test
    fun deviceOriginNormalizesScenarioAndHistoryIsSortedByTimestampThenMetric() = withDatabase { _, _, database ->
        val source = SqliteGreenhouseHistorySource(database)
        val early = sample(now - 1.hours, 11.2, GreenhouseMetric.SOIL_MOISTURE)
        val late = sample(now, 22.3)
        source.storeAndRead(params(listOf(late), MeasurementOrigin.DEVICE, GreenhouseScenario.HOT_AND_DRY))
        assertEquals(listOf(early, late), source.storeAndRead(params(listOf(early), MeasurementOrigin.DEVICE, GreenhouseScenario.NOT_INSTALLED)))
        assertEquals(listOf(early, late), source.storeAndRead(params(origin = MeasurementOrigin.DEVICE, scenario = GreenhouseScenario.CONNECTION_ERROR)))
    }

    @Test
    fun simulatorDeviceAndDemoOriginsNeverOverwriteSameMetricAndTimestamp() = withDatabase { _, _, database ->
        val source = SqliteGreenhouseHistorySource(database)
        val demo = sample(now, 11.1)
        val device = sample(now, 22.2)
        val simulator = sample(now, 0.0)
        source.storeAndRead(params(listOf(demo), origin = MeasurementOrigin.DEMO))
        source.storeAndRead(params(listOf(device), origin = MeasurementOrigin.DEVICE))
        source.storeAndRead(params(listOf(simulator), origin = MeasurementOrigin.SIMULATOR))
        assertEquals(listOf(demo), source.storeAndRead(params(origin = MeasurementOrigin.DEMO)))
        assertEquals(listOf(device), source.storeAndRead(params(origin = MeasurementOrigin.DEVICE)))
        assertEquals(listOf(simulator), source.storeAndRead(params(origin = MeasurementOrigin.SIMULATOR)))
    }

    @Test
    fun simulatorHistorySurvivesReopenWithoutMixingDemoOrScenarioChanges() = withDatabase { context, name, database ->
        val source = SqliteGreenhouseHistorySource(database)
        val early = sample(now - 1.hours, 0.0, GreenhouseMetric.SOIL_MOISTURE)
        val late = sample(now, 24.5)
        source.storeAndRead(params(listOf(late, early), origin = MeasurementOrigin.SIMULATOR, scenario = GreenhouseScenario.HOT_AND_DRY))
        source.storeAndRead(params(listOf(sample(now, 99.0)), origin = MeasurementOrigin.DEMO))
        database.close()
        GreenhouseMeasurementsDatabase(context, name).use { reopened ->
            val actual = SqliteGreenhouseHistorySource(reopened).storeAndRead(params(origin = MeasurementOrigin.SIMULATOR,
                scenario = GreenhouseScenario.CONNECTION_ERROR))
            assertEquals(listOf(early, late), actual)
            assertEquals(0.0, actual.first().value!!, 0.0)
        }
    }

    @Test
    fun simulatorUrlAndZoneHistoryKeysNeverMixSameMetricTimestampOrAdoptLegacyUnkeyedRowsAfterReopen() = withDatabase { context, name, database ->
        val source = SqliteGreenhouseHistorySource(database)
        val key = "SIMULATOR:http://site-a:8080:zone-1"
        val otherUrl = "SIMULATOR:http://site-b:8080:zone-1"
        val otherZone = "SIMULATOR:http://site-a:8080:zone-2"
        val legacy = sample(now, 99.9)
        val first = sample(now, 0.0)
        val second = sample(now, 17.2)
        val third = sample(now, 26.3)
        source.storeAndRead(params(listOf(legacy), origin = MeasurementOrigin.SIMULATOR))
        source.storeAndRead(params(listOf(first), origin = MeasurementOrigin.SIMULATOR, sourceKey = key))
        source.storeAndRead(params(listOf(second), origin = MeasurementOrigin.SIMULATOR, sourceKey = otherUrl))
        source.storeAndRead(params(listOf(third), origin = MeasurementOrigin.SIMULATOR, sourceKey = otherZone))
        database.close()
        GreenhouseMeasurementsDatabase(context, name).use { reopened ->
            val after = SqliteGreenhouseHistorySource(reopened)
            assertEquals(listOf(first), after.storeAndRead(params(origin = MeasurementOrigin.SIMULATOR,
                scenario = GreenhouseScenario.HOT_AND_DRY, sourceKey = key)))
            assertEquals(listOf(second), after.storeAndRead(params(origin = MeasurementOrigin.SIMULATOR, sourceKey = otherUrl)))
            assertEquals(listOf(third), after.storeAndRead(params(origin = MeasurementOrigin.SIMULATOR, sourceKey = otherZone)))
            assertEquals(listOf(legacy), after.storeAndRead(params(origin = MeasurementOrigin.SIMULATOR)))
            assertEquals(emptyList<GreenhouseSample>(), after.storeAndRead(params(origin = MeasurementOrigin.SIMULATOR,
                sourceKey = "SIMULATOR:http://unseen:8080:zone-1")))
            reopened.readableDatabase.rawQuery("SELECT COUNT(*) FROM measurements", null).use {
                assertTrue(it.moveToFirst()); assertEquals(4, it.getInt(0))
            }
        }
    }

    @Test
    fun demoRetainsScenarioIsolationAndIgnoresRestSourceKeys() = withDatabase { _, _, database ->
        val source = SqliteGreenhouseHistorySource(database)
        val normal = sample(now, 21.1)
        val hot = sample(now, 35.2)
        source.storeAndRead(params(listOf(normal), sourceKey = "SIMULATOR:http://site-a:8080:zone-1"))
        source.storeAndRead(params(listOf(hot), scenario = GreenhouseScenario.HOT_AND_DRY,
            sourceKey = "SIMULATOR:http://site-a:8080:zone-1"))
        assertEquals(listOf(normal), source.storeAndRead(params(sourceKey = "SIMULATOR:http://site-b:8080:zone-2")))
        assertEquals(listOf(hot), source.storeAndRead(params(scenario = GreenhouseScenario.HOT_AND_DRY)))
        assertEquals(emptyList<GreenhouseSample>(), source.storeAndRead(params(scenario = GreenhouseScenario.STALE)))
    }

    private fun withDatabase(block: suspend (Context, String, GreenhouseMeasurementsDatabase) -> Unit) = runBlocking {
        // Robolectric's default directory embeds the long test method/package names;
        // sqlite4java on Windows cannot open those >MAX_PATH paths. Only the sandbox
        // path is replaced; SQLiteOpenHelper, schema, SQL, transactions and disk IO are real.
        val context = ShortDatabaseContext(RuntimeEnvironment.getApplication(), temporary.root)
        val name = "qa.db"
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
