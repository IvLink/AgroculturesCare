package link.agroculturescare.domain.usecase

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.runTest
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.data.local.GreenhouseHistorySource
import link.agroculturescare.data.local.GreenhouseSnapshotSource
import link.agroculturescare.data.remote.GreenhouseSource
import link.agroculturescare.data.repository.GreenhouseHistoryRepository
import link.agroculturescare.data.repository.GreenhouseRepository
import link.agroculturescare.data.repository.GreenhouseSnapshotRepository
import link.agroculturescare.domain.GreenhouseClockProvider
import link.agroculturescare.domain.GreenhouseSnapshotCacheKeyProvider
import link.agroculturescare.greenhouse.model.*
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.*
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Instant

internal class LoadGreenhouseUseCaseSnapshotTest {
    private val now = Instant.parse("2026-10-12T12:00:00.123456789Z")
    private val key = "http://qa-site:8080|zone-1"
    private val calls = mutableListOf<String>()
    private val networkFailure = BusinessException.BlockingException(null, key = ErrorKeys.CONNECTION)
    private var remoteFailure: Throwable? = networkFailure
    private var remoteAction: (suspend () -> Unit)? = null
    private val input = GreenhouseSnapshot(
        readings = listOf(
            SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 35.1, now, SensorStatus.CURRENT, "air-1", "pc-1", "zone-1"),
            SensorReading(GreenhouseMetric.SOIL_MOISTURE, 0.0, now - 16.minutes, SensorStatus.CURRENT, "soil-1", "pc-1", "zone-1"),
            SensorReading(GreenhouseMetric.AIR_HUMIDITY, null, null, SensorStatus.ERROR),
            SensorReading(GreenhouseMetric.SOIL_TEMPERATURE, null, null, SensorStatus.NOT_INSTALLED),
        ),
        history = listOf(
            GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, now - 24.hours - 1.nanoseconds, 99.9),
            GreenhouseSample(GreenhouseMetric.SOIL_MOISTURE, now - 24.hours, null),
            GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, now, 0.0),
            GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, now + 1.nanoseconds, 88.8),
        ),
        weather = WeatherOverview(now, 19.2, 63.7, listOf(WeatherForecast(now + 1.hours, 18.3, 0.4))),
        events = listOf(GreenhouseEvent.OVERHEAT), weatherFailure = WeatherFailure.NETWORK,
        measurementOrigin = MeasurementOrigin.SIMULATOR,
        zoneId = "zone-1", zoneName = "North bed", deviceId = "pc-1", deviceName = "QA PC",
        historyWindowEnd = now,
    )
    private var cached: GreenhouseSnapshot? = input
    private var readFailure: Throwable? = null
    private var writeFailure: Throwable? = null
    private val reads = mutableListOf<String>()
    private val writes = mutableListOf<Pair<String, GreenhouseSnapshot>>()
    private val resolved = mutableListOf<Throwable>()
    private val keyScenarios = mutableListOf<GreenhouseScenario>()
    private var configuredKey: String? = key
    private val source = object : GreenhouseSnapshotSource {
        override suspend fun load(key: String): GreenhouseSnapshot? {
            calls += "disk-load"
            reads += key
            readFailure?.let { throw it }
            return cached
        }
        override suspend fun store(key: String, snapshot: GreenhouseSnapshot) {
            calls += "disk-store"
            writes += key to snapshot
            writeFailure?.let { throw it }
            cached = snapshot
        }
    }
    private val repository = GreenhouseRepository(object : GreenhouseSource {
        override suspend fun load(scenario: GreenhouseScenario, period: GreenhouseHistoryPeriod): GreenhouseSnapshot {
            calls += "network:$scenario"
            remoteAction?.invoke()
            remoteFailure?.let { throw it }
            return input
        }
    })
    private val resolver = object : ExceptionsResolver {
        override fun resolveException(exception: Throwable): BusinessException {
            resolved += exception
            return exception as? BusinessException ?: BusinessException.BlockingException(exception)
        }
    }
    private val keys = GreenhouseSnapshotCacheKeyProvider { scenario ->
        keyScenarios += scenario
        configuredKey
    }
    private fun loader(
        weather: UseCase<Unit, WeatherOverview>? = null,
        history: GreenhouseHistoryRepository? = null,
        snapshots: GreenhouseSnapshotRepository? = GreenhouseSnapshotRepository(source),
        keyProvider: GreenhouseSnapshotCacheKeyProvider? = keys,
    ) = LoadGreenhouseUseCase(repository, GreenhouseClockProvider { now }, EmptyCoroutineContext, resolver,
        weather = weather, historyRepository = history, snapshotRepository = snapshots, snapshotKeyProvider = keyProvider)

    @Test
    fun `when cold network load fails then disk snapshot has stale readings exact metadata and bounded history`() = runTest {
        val result = loader().execute(GreenhouseScenario.NORMAL).getOrThrow()
        assertEquals(input.copy(
            readings = listOf(input.readings[0].copy(status = SensorStatus.STALE), input.readings[1].copy(status = SensorStatus.STALE),
                input.readings[2], input.readings[3]),
            history = listOf(input.history[1], input.history[2]), events = emptyList(), weather = null, weatherFailure = null,
            isPreviousMeasurement = true, telemetryFailure = TelemetryFailure.CONNECTION,
        ), result)
        assertEquals(listOf("network:NORMAL", "disk-load"), calls)
        assertEquals(listOf(key), reads)
        assertEquals(listOf(GreenhouseScenario.NORMAL), keyScenarios)
        assertEquals(emptyList(), writes)
        assertEquals(emptyList(), resolved)
    }

    @Test
    fun `when cached telemetry is returned then neither weather nor history storage is invoked`() = runTest {
        val weather = object : UseCase<Unit, WeatherOverview> {
            override suspend fun execute(param: Unit): Result<WeatherOverview> = error("Weather must not run offline")
        }
        val history = GreenhouseHistoryRepository(GreenhouseHistorySource { error("History must not be rewritten offline") })
        assertEquals(TelemetryFailure.CONNECTION, loader(weather, history).execute(GreenhouseScenario.NORMAL).getOrThrow().telemetryFailure)
        assertEquals(emptyList(), writes)
        assertEquals(input, cached, "Failed refresh must leave the durable last successful payload unchanged")
    }

    @Test
    fun `when business failures have known keys then cached snapshot reports exact telemetry reason`() = runTest {
        listOf(
            ErrorKeys.CONNECTION to TelemetryFailure.CONNECTION,
            ErrorKeys.TIMEOUT to TelemetryFailure.TIMEOUT,
            ErrorKeys.SERVICE to TelemetryFailure.SERVICE,
            ErrorKeys.REQUEST_REJECTED to TelemetryFailure.SERVICE,
            ErrorKeys.INVALID_RESPONSE to TelemetryFailure.INVALID_RESPONSE,
            "unrecognized" to TelemetryFailure.UNKNOWN,
        ).forEach { (errorKey, expected) ->
            remoteFailure = BusinessException.BlockingException(null, key = errorKey)
            assertEquals(expected, loader().execute(GreenhouseScenario.NORMAL).getOrThrow().telemetryFailure, errorKey)
        }
        assertEquals(List(6) { key }, reads)
        assertEquals(emptyList(), writes)
    }

    @Test
    fun `when ordinary remote failure has no business key then cached warning is unknown`() = runTest {
        remoteFailure = IllegalStateException("unexpected transport")
        assertEquals(TelemetryFailure.UNKNOWN, loader().execute(GreenhouseScenario.NORMAL).getOrThrow().telemetryFailure)
    }

    @Test
    fun `when disk cache is absent then original network error reaches resolver`() = runTest {
        cached = null
        assertSame(networkFailure, loader().execute(GreenhouseScenario.NORMAL).exceptionOrNull())
        assertEquals<List<Throwable>>(listOf(networkFailure), resolved)
        assertEquals(listOf(key), reads)
        assertEquals(emptyList(), writes)
    }

    @Test
    fun `when disk cache read fails ordinarily then original network error is not replaced`() = runTest {
        readFailure = IllegalArgumentException("corrupt payload")
        assertSame(networkFailure, loader().execute(GreenhouseScenario.NORMAL).exceptionOrNull())
        assertEquals<List<Throwable>>(listOf(networkFailure), resolved)
        assertEquals(emptyList(), writes)
    }

    @Test
    fun `when cache key is unavailable then no demo or cross-endpoint disk fallback is attempted`() = runTest {
        configuredKey = null
        assertSame(networkFailure, loader().execute(GreenhouseScenario.HOT_AND_DRY).exceptionOrNull())
        assertEquals(listOf(GreenhouseScenario.HOT_AND_DRY), keyScenarios)
        assertEquals(emptyList(), reads)
        assertEquals(emptyList(), writes)
    }

    @Test
    fun `when optional cache collaborators are absent then original failure still propagates`() = runTest {
        assertSame(networkFailure, loader(snapshots = null).execute(GreenhouseScenario.NORMAL).exceptionOrNull())
        assertSame(networkFailure, loader(keyProvider = null).execute(GreenhouseScenario.NORMAL).exceptionOrNull())
        assertEquals(emptyList(), reads)
        assertEquals(emptyList(), writes)
    }

    @Test
    fun `when fresh telemetry succeeds then normalized sensor snapshot is saved before weather`() = runTest {
        remoteFailure = null
        val durable = listOf(GreenhouseSample(GreenhouseMetric.SOIL_MOISTURE, now - 2.hours, 47.3))
        val historyRequests = mutableListOf<StoreSensorHistoryParams>()
        val history = GreenhouseHistoryRepository(GreenhouseHistorySource { params ->
            calls += "history"
            historyRequests += params
            durable
        })
        val weather = object : UseCase<Unit, WeatherOverview> {
            override suspend fun execute(param: Unit): Result<WeatherOverview> {
                calls += "weather"
                assertEquals(1, writes.size, "A later weather failure must not prevent saving received telemetry")
                return Result.failure(IllegalStateException("weather unavailable"))
            }
        }
        val normalized = input.copy(readings = listOf(input.readings[0], input.readings[1].copy(status = SensorStatus.STALE),
            input.readings[2], input.readings[3]), history = durable, events = emptyList())
        assertEquals(normalized.copy(weather = null, weatherFailure = WeatherFailure.NETWORK),
            loader(weather, history).execute(GreenhouseScenario.NORMAL).getOrThrow())
        assertEquals(listOf(key to normalized.copy(weather = null, weatherFailure = null, events = emptyList(),
            isPreviousMeasurement = false, telemetryFailure = null)), writes)
        assertEquals(listOf("network:NORMAL", "history", "disk-store", "weather"), calls)
        assertEquals(listOf(StoreSensorHistoryParams(
            origin = MeasurementOrigin.SIMULATOR, scenario = GreenhouseScenario.NORMAL,
            samples = listOf(input.history[0], input.history[1], input.history[2], GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, now, 35.1)),
            since = now - 168.hours, until = now, sourceKey = key,
        )), historyRequests, "The same endpoint-zone key must isolate both persisted history and the latest snapshot")
        assertEquals(emptyList(), reads)
    }

    @Test
    fun `when optional disk write fails ordinarily then fresh payload is not masked`() = runTest {
        remoteFailure = null
        writeFailure = IllegalStateException("disk full")
        val expected = input.copy(readings = listOf(input.readings[0], input.readings[1].copy(status = SensorStatus.STALE),
            input.readings[2], input.readings[3]), events = emptyList(), history = listOf(input.history[1], input.history[2]))
        assertEquals(expected, loader().execute(GreenhouseScenario.NORMAL).getOrThrow())
        assertEquals(1, writes.size)
        assertEquals(emptyList(), resolved)
        assertEquals(emptyList(), reads)
    }

    @Test
    fun `when network cancels then disk fallback and resolver are bypassed`() = runTest {
        remoteFailure = CancellationException("network cancelled")
        assertFailsWith<CancellationException> { loader().execute(GreenhouseScenario.NORMAL) }
        assertEquals(emptyList(), reads)
        assertEquals(emptyList(), writes)
        assertEquals(emptyList(), resolved)
    }

    @Test
    fun `when network throws ordinary error after caller cancellation then disk fallback never starts`() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        remoteAction = { withContext(NonCancellable) { entered.complete(Unit); release.await() } }
        var returned = false
        val operation = launch { loader().execute(GreenhouseScenario.NORMAL); returned = true }
        entered.await(); operation.cancel(); release.complete(Unit); operation.join()
        assertTrue(operation.isCancelled)
        assertFalse(returned)
        assertEquals(listOf("network:NORMAL"), calls)
        assertEquals(emptyList(), reads)
        assertEquals(emptyList(), writes)
        assertEquals(emptyList(), resolved)
    }

    @Test
    fun `when network returns success after caller cancellation then no cache or weather work starts`() = runTest {
        remoteFailure = null
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        remoteAction = { withContext(NonCancellable) { entered.complete(Unit); release.await() } }
        var weatherCalls = 0
        val weather = object : UseCase<Unit, WeatherOverview> {
            override suspend fun execute(param: Unit): Result<WeatherOverview> {
                weatherCalls++
                return Result.success(input.weather!!)
            }
        }
        val operation = launch { loader(weather).execute(GreenhouseScenario.NORMAL) }
        entered.await(); operation.cancel(); release.complete(Unit); operation.join()
        assertTrue(operation.isCancelled)
        assertEquals(0, weatherCalls)
        assertEquals(listOf("network:NORMAL"), calls)
        assertEquals(emptyList(), reads)
        assertEquals(emptyList(), writes)
        assertEquals(emptyList(), resolved)
    }

    @Test
    fun `when custom weather returns cancellation as failure then cancellation still escapes`() = runTest {
        remoteFailure = null
        val weather = object : UseCase<Unit, WeatherOverview> {
            override suspend fun execute(param: Unit) = Result.failure<WeatherOverview>(CancellationException("wrapped weather cancellation"))
        }
        assertFailsWith<CancellationException> { loader(weather).execute(GreenhouseScenario.NORMAL) }
        assertEquals(emptyList(), resolved)
    }

    @Test
    fun `when custom weather returns fatal as failure then fatal still escapes`() = runTest {
        remoteFailure = null
        val fatal = AssertionError("wrapped weather fatal")
        val weather = object : UseCase<Unit, WeatherOverview> {
            override suspend fun execute(param: Unit) = Result.failure<WeatherOverview>(fatal)
        }
        assertOriginalFatal(fatal, assertFailsWith<AssertionError> { loader(weather).execute(GreenhouseScenario.NORMAL) })
        assertEquals(emptyList(), resolved)
    }

    @Test
    fun `when network fails fatally then disk fallback and resolver are bypassed`() = runTest {
        val fatal = AssertionError("network fatal")
        remoteFailure = fatal
        assertOriginalFatal(fatal, assertFailsWith<AssertionError> { loader().execute(GreenhouseScenario.NORMAL) })
        assertEquals(emptyList(), reads)
        assertEquals(emptyList(), resolved)
    }

    @Test
    fun `when disk read cancels then cancellation is not replaced by network error`() = runTest {
        readFailure = CancellationException("disk read cancelled")
        assertFailsWith<CancellationException> { loader().execute(GreenhouseScenario.NORMAL) }
        assertEquals(listOf(key), reads)
        assertEquals(emptyList(), resolved)
    }

    @Test
    fun `when disk read fails fatally then fatal error is not replaced by network error`() = runTest {
        val fatal = AssertionError("disk read fatal")
        readFailure = fatal
        assertOriginalFatal(fatal, assertFailsWith<AssertionError> { loader().execute(GreenhouseScenario.NORMAL) })
        assertEquals(emptyList(), resolved)
    }

    @Test
    fun `when disk write cancels then cancellation propagates without weather work`() = runTest {
        remoteFailure = null
        writeFailure = CancellationException("disk write cancelled")
        val weather = object : UseCase<Unit, WeatherOverview> {
            override suspend fun execute(param: Unit): Result<WeatherOverview> = error("Weather after cancelled write")
        }
        assertFailsWith<CancellationException> { loader(weather).execute(GreenhouseScenario.NORMAL) }
        assertEquals(1, writes.size)
        assertEquals(emptyList(), resolved)
    }

    @Test
    fun `when disk write fails fatally then fatal error propagates instead of fresh success`() = runTest {
        remoteFailure = null
        val fatal = AssertionError("disk write fatal")
        writeFailure = fatal
        assertOriginalFatal(fatal, assertFailsWith<AssertionError> { loader().execute(GreenhouseScenario.NORMAL) })
        assertEquals(1, writes.size)
        assertEquals(emptyList(), resolved)
    }

    private fun assertOriginalFatal(expected: AssertionError, actual: AssertionError) {
        assertEquals(expected.message, actual.message)
        // JVM coroutine stack-trace recovery may copy the error with the original as its cause.
        assertSame(expected, actual.cause ?: actual)
    }
}
