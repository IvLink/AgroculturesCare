package link.agroculturescare.domain.usecase

import kotlinx.coroutines.test.runTest
import link.agroculturescare.core.error.BlockingExceptionsResolver
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.data.local.GreenhouseSnapshotSource
import link.agroculturescare.data.remote.GreenhouseSource
import link.agroculturescare.data.repository.GreenhouseRepository
import link.agroculturescare.data.repository.GreenhouseSnapshotRepository
import link.agroculturescare.domain.GreenhouseClockProvider
import link.agroculturescare.domain.GreenhouseSnapshotCacheKeyProvider
import link.agroculturescare.domain.exception.SiteTelemetryException
import link.agroculturescare.greenhouse.model.*
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.*
import kotlin.time.Instant
import kotlin.time.Duration.Companion.seconds

internal class LoadGreenhouseUseCaseServerEventsTest {
    private val now = Instant.parse("2026-10-12T12:00:00Z")
    private val event = ServerGreenhouseEvent("event-17", "zone-1", "pc-9", "air", GreenhouseMetric.AIR_TEMPERATURE,
        "celsius", GreenhouseEvent.OVERHEAT, ServerEventStatus.ACTIVE, now - 45.seconds, now - 15.seconds,
        null, now, 35.5, ServerEventDataQuality.CURRENT, 30.0, 28.0, 30, 15)
    private val input = GreenhouseSnapshot(listOf(SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 35.5, now, SensorStatus.CURRENT)),
        emptyList(), null, events = listOf(GreenhouseEvent.OVERHEAT), measurementOrigin = MeasurementOrigin.SIMULATOR, serverEvents = listOf(event), historyWindowEnd = now)
    private var remote = input
    private var failure: Throwable? = null
    private var cached: GreenhouseSnapshot? = null
    private val calls = mutableListOf<String>()
    private val writes = mutableListOf<Pair<String, GreenhouseSnapshot>>()
    private val source = object : GreenhouseSource {
        override suspend fun load(scenario: GreenhouseScenario, period: GreenhouseHistoryPeriod): GreenhouseSnapshot {
            calls += "network:$scenario"
            failure?.let { throw it }
            return remote
        }
    }
    private val disk = object : GreenhouseSnapshotSource {
        override suspend fun load(key: String): GreenhouseSnapshot? { calls += "load:$key"; return cached }
        override suspend fun store(key: String, snapshot: GreenhouseSnapshot) { writes += key to snapshot; cached = snapshot }
    }
    private val loader = LoadGreenhouseUseCase(GreenhouseRepository(source), GreenhouseClockProvider { now }, EmptyCoroutineContext,
        BlockingExceptionsResolver(), snapshotRepository = GreenhouseSnapshotRepository(disk), snapshotKeyProvider = GreenhouseSnapshotCacheKeyProvider { "server-zone" })

    @Test
    fun `when online server episodes arrive then they survive but disk snapshot has no statuses`() = runTest {
        assertEquals(input.copy(events = emptyList()), loader.execute(GreenhouseScenario.NORMAL).getOrThrow())
        assertEquals(listOf("server-zone" to input.copy(events = emptyList(), serverEvents = emptyList())), writes)
        assertEquals(listOf("network:NORMAL"), calls)
    }
    @Test
    fun `when server sends no confirmed episode then instantaneous threshold does not trigger one`() = runTest {
        remote = input.copy(serverEvents = emptyList())
        assertEquals(remote.copy(events = emptyList()), loader.execute(GreenhouseScenario.HOT_AND_DRY).getOrThrow())
        assertEquals(listOf("network:HOT_AND_DRY"), calls)
    }
    @Test
    fun `when cache includes old episode statuses then offline restores sensors without event claims or writes`() = runTest {
        cached = input
        failure = SiteTelemetryException(ErrorKeys.CONNECTION)
        val expected = input.copy(readings = input.readings.map { it.copy(status = SensorStatus.STALE) }, events = emptyList(),
            serverEvents = emptyList(), isPreviousMeasurement = true, telemetryFailure = TelemetryFailure.CONNECTION)
        assertEquals(expected, loader.execute(GreenhouseScenario.NORMAL).getOrThrow())
        assertEquals(input, cached)
        assertEquals(emptyList(), writes)
        assertEquals(listOf("network:NORMAL", "load:server-zone"), calls)
    }
    @Test
    fun `when legacy demo breaches then instantaneous demo behavior is unchanged`() = runTest {
        remote = input.copy(measurementOrigin = MeasurementOrigin.DEMO, serverEvents = emptyList())
        assertEquals(remote, loader.execute(GreenhouseScenario.HOT_AND_DRY).getOrThrow())
    }
}
