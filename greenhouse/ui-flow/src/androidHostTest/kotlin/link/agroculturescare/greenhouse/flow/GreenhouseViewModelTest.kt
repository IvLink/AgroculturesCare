package link.agroculturescare.greenhouse.flow

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.TimeZone
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.greenhouse.model.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
internal class GreenhouseViewModelTest {
    @Test
    fun `when initialized then normal scenario loads once through mapper with loading transition`() = withViewModel {
        val vm = viewModel
        assertEquals(GreenhouseViewState(isLoading = true), vm.state.value)
        val request = awaitRequest()
        assertEquals(GreenhouseScenario.NORMAL, request.scenario)
        request.reply.complete(Result.success(snapshot))
        assertEquals(GreenhouseViewState(data = dashboard), awaitIdle())
        assertEquals(listOf(GreenhouseScenario.NORMAL), requests)
        assertEquals(listOf(snapshot), mapper.snapshots)
        assertEquals(emptyList(), mapper.failures)
    }

    @Test
    fun `when saved selections exist then initial load restores both scenario and metric`() = withViewModel(
        mapOf("greenhouse.scenario" to "STALE", "greenhouse.metric" to "SOIL_MOISTURE"),
    ) {
        assertEquals(GreenhouseViewState(isLoading = true, scenario = GreenhouseScenario.STALE, selectedMetric = GreenhouseMetric.SOIL_MOISTURE), viewModel.state.value)
        val request = awaitRequest()
        assertEquals(GreenhouseScenario.STALE, request.scenario)
        request.reply.complete(Result.success(snapshot))
        assertEquals(GreenhouseViewState(scenario = GreenhouseScenario.STALE, selectedMetric = GreenhouseMetric.SOIL_MOISTURE, data = dashboard), awaitIdle())
    }

    @Test
    fun `when saved enum names are invalid then safe defaults are loaded`() = withViewModel(
        mapOf("greenhouse.scenario" to "removed-scenario", "greenhouse.metric" to "removed-metric"),
    ) {
        assertEquals(GreenhouseViewState(isLoading = true), viewModel.state.value)
        finishInitialLoad()
        assertEquals(listOf(GreenhouseScenario.NORMAL), requests)
        assertEquals(GreenhouseViewState(data = dashboard), viewModel.state.value)
    }

    @Test
    fun `when metric is selected then only local selection and saved metric change`() = withViewModel {
        finishInitialLoad()
        viewModel.onUIEvent(GreenhouseUIEvent.OnMetricSelected(GreenhouseMetric.AIR_HUMIDITY))
        runCurrent()
        assertEquals(GreenhouseViewState(selectedMetric = GreenhouseMetric.AIR_HUMIDITY, data = dashboard), viewModel.state.value)
        assertEquals("AIR_HUMIDITY", saved.get<String>("greenhouse.metric"))
        assertEquals(listOf(GreenhouseScenario.NORMAL), requests)
        assertEquals(listOf(snapshot), mapper.snapshots)
    }

    @Test
    fun `when scenario changes then old data clears and new scenario is loaded and saved`() = withViewModel {
        finishInitialLoad()
        mapper.dashboard = dashboard.copy(weatherTemperature = "new-scenario")
        viewModel.onUIEvent(GreenhouseUIEvent.OnScenarioSelected(GreenhouseScenario.HOT_AND_DRY))
        assertEquals(GreenhouseViewState(isLoading = true, scenario = GreenhouseScenario.HOT_AND_DRY), viewModel.state.value)
        assertEquals("HOT_AND_DRY", saved.get<String>("greenhouse.scenario"))
        val request = awaitRequest()
        assertEquals(GreenhouseScenario.HOT_AND_DRY, request.scenario)
        val nextSnapshot = snapshot.copy(events = listOf(GreenhouseEvent.OVERHEAT))
        request.reply.complete(Result.success(nextSnapshot))
        assertEquals(GreenhouseViewState(scenario = GreenhouseScenario.HOT_AND_DRY, data = mapper.dashboard), awaitIdle())
        assertEquals(listOf(GreenhouseScenario.NORMAL, GreenhouseScenario.HOT_AND_DRY), requests)
        assertEquals(listOf(snapshot, nextSnapshot), mapper.snapshots)
    }

    @Test
    fun `when new scenario fails then previous scenario data is not shown under new label`() = withViewModel {
        finishInitialLoad()
        viewModel.onUIEvent(GreenhouseUIEvent.OnScenarioSelected(GreenhouseScenario.CONNECTION_ERROR))
        val request = awaitRequest()
        val failure = IllegalStateException("connection scenario")
        request.reply.complete(Result.failure(failure))
        assertEquals(GreenhouseViewState(scenario = GreenhouseScenario.CONNECTION_ERROR, blockingError = GreenhouseUIError.LOAD_FAILED), awaitIdle())
        assertMappedFailure(failure)
        assertEquals(listOf(snapshot), mapper.snapshots)
    }

    @Test
    fun `when refresh fails then cached data remains and retry clears error before replacing data`() = withViewModel {
        finishInitialLoad()
        viewModel.onRefresh()
        assertEquals(GreenhouseViewState(isLoading = true, data = dashboard), viewModel.state.value)
        val failure = IllegalArgumentException("refresh unavailable")
        awaitRequest().reply.complete(Result.failure(failure))
        assertEquals(GreenhouseViewState(data = dashboard.copy(isPreviousMeasurement = true), uiError = GreenhouseUIError.LOAD_FAILED), awaitIdle())
        assertMappedFailure(failure)

        viewModel.onUIEvent(GreenhouseUIEvent.OnRefresh)
        assertEquals(GreenhouseViewState(isLoading = true, data = dashboard.copy(isPreviousMeasurement = true)), viewModel.state.value)
        mapper.dashboard = dashboard.copy(weatherHumidity = "new-refresh")
        val nextSnapshot = snapshot.copy(weather = snapshot.weather!!.copy(humidityPct = 77.2))
        awaitRequest().reply.complete(Result.success(nextSnapshot))
        assertEquals(GreenhouseViewState(data = mapper.dashboard), awaitIdle())
        assertEquals(List(3) { GreenhouseScenario.NORMAL }, requests)
        assertEquals(listOf(snapshot, nextSnapshot), mapper.snapshots)
    }

    @Test
    fun `when initial load is in flight then refresh and scenario changes are ignored but metric is saved`() = withViewModel {
        val vm = viewModel
        val request = awaitRequest()
        vm.onRefresh()
        vm.onUIEvent(GreenhouseUIEvent.OnRefresh)
        vm.onUIEvent(GreenhouseUIEvent.OnScenarioSelected(GreenhouseScenario.STALE))
        vm.onUIEvent(GreenhouseUIEvent.OnMetricSelected(GreenhouseMetric.SOIL_TEMPERATURE))
        runCurrent()
        assertEquals(GreenhouseViewState(isLoading = true, selectedMetric = GreenhouseMetric.SOIL_TEMPERATURE), vm.state.value)
        assertNull(saved.get<String>("greenhouse.scenario"))
        assertEquals("SOIL_TEMPERATURE", saved.get<String>("greenhouse.metric"))
        request.reply.complete(Result.success(snapshot))
        assertEquals(GreenhouseViewState(selectedMetric = GreenhouseMetric.SOIL_TEMPERATURE, data = dashboard), awaitIdle())
        assertEquals(listOf(GreenhouseScenario.NORMAL), requests)
    }

    @Test
    fun `when refresh is in flight or same scenario is selected then no extra load is started`() = withViewModel {
        finishInitialLoad()
        viewModel.onUIEvent(GreenhouseUIEvent.OnScenarioSelected(GreenhouseScenario.NORMAL))
        runCurrent()
        assertEquals(GreenhouseViewState(data = dashboard), viewModel.state.value)
        viewModel.onRefresh()
        val request = awaitRequest()
        viewModel.onRefresh()
        viewModel.onUIEvent(GreenhouseUIEvent.OnRefresh)
        runCurrent()
        request.reply.complete(Result.success(snapshot))
        assertEquals(GreenhouseViewState(data = dashboard), awaitIdle())
        assertEquals(List(2) { GreenhouseScenario.NORMAL }, requests)
    }

    @Test
    fun `when lazy use case resolution throws then loading ends with mapped error and no execute call`() = withViewModel {
        val failure = IllegalStateException("lazy DI failed")
        resolutionFailure = failure
        viewModel
        assertEquals(GreenhouseViewState(blockingError = GreenhouseUIError.LOAD_FAILED), awaitIdle())
        assertEquals(emptyList(), requests)
        assertMappedFailure(failure)
        assertEquals(emptyList(), mapper.snapshots)
    }

    @Test
    fun `when initial execute throws then error is mapped and retry can load data`() = withViewModel {
        val failure = IllegalArgumentException("unexpected loader failure")
        executeFailure = failure
        viewModel
        assertEquals(GreenhouseViewState(blockingError = GreenhouseUIError.LOAD_FAILED), awaitIdle())
        assertMappedFailure(failure)
        assertEquals(listOf(GreenhouseScenario.NORMAL), requests)
        executeFailure = null
        viewModel.onRefresh()
        assertEquals(GreenhouseViewState(isLoading = true), viewModel.state.value)
        awaitRequest().reply.complete(Result.success(snapshot))
        assertEquals(GreenhouseViewState(data = dashboard), awaitIdle())
        assertEquals(List(2) { GreenhouseScenario.NORMAL }, requests)
    }

    @Test
    fun `when owner is cleared during load then cancellation is not shown as error or mapped to data`() = withViewModel {
        val vm = viewModel
        val request = awaitRequest()
        store.clear()
        runCurrent()
        request.reply.complete(Result.success(snapshot))
        runCurrent()
        assertEquals(GreenhouseViewState(isLoading = true), vm.state.value)
        assertEquals(emptyList(), mapper.snapshots)
        assertEquals(emptyList(), mapper.failures)
    }

    @Test
    fun `when initial returned failure is unknown then blocking retry replaces it with data`() = withViewModel {
        viewModel
        awaitRequest().reply.complete(Result.failure(IllegalStateException("initial returned failure")))
        assertEquals(GreenhouseViewState(blockingError = GreenhouseUIError.LOAD_FAILED), awaitIdle())
        viewModel.onRefresh()
        assertEquals(GreenhouseViewState(isLoading = true), viewModel.state.value)
        awaitRequest().reply.complete(Result.success(snapshot))
        assertEquals(GreenhouseViewState(data = dashboard), awaitIdle())
        assertEquals(List(2) { GreenhouseScenario.NORMAL }, requests)
    }

    @Test
    fun `when initial returned business warning is known then it is not promoted to blocking`() = withViewModel {
        viewModel
        awaitRequest().reply.complete(Result.failure(BusinessException.WarningException(null, message = "known warning")))
        assertEquals(GreenhouseViewState(uiError = GreenhouseUIError.LOAD_FAILED), awaitIdle())
        assertEquals(emptyList(), mapper.snapshots)
    }

    @Test
    fun `when blocking refresh fails with cached data then only inline warning is shown`() = withViewModel {
        finishInitialLoad()
        viewModel.onRefresh()
        awaitRequest().reply.complete(Result.failure(BusinessException.BlockingException(null, message = "database unavailable")))
        assertEquals(GreenhouseViewState(data = dashboard.copy(isPreviousMeasurement = true), uiError = GreenhouseUIError.LOAD_FAILED), awaitIdle())
        assertEquals(listOf(snapshot), mapper.snapshots)
    }

    @Test
    fun `when simulator refresh fails then retry keeps previous measurements and successful recovery alone restores freshness`() = withViewModel(
        measurementOrigin = MeasurementOrigin.SIMULATOR,
    ) {
        val time = Instant.parse("2026-10-11T12:00:00Z")
        val remote = GreenhouseSnapshot(
            readings = listOf(SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 35.1, time, SensorStatus.CURRENT)),
            history = listOf(GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, time, 35.1)),
            weather = null, measurementOrigin = MeasurementOrigin.SIMULATOR,
            zoneId = "zone-1", zoneName = "QA bed", deviceId = "simulator-1", deviceName = "QA PC",
        )
        val initial = dashboard.copy(
            readings = persistentListOf(GreenhouseReadingUiModel(GreenhouseMetric.AIR_TEMPERATURE, "35.1", "11.10 12:00", SensorStatus.CURRENT)),
            history = persistentListOf(GreenhouseChartPointUiModel(GreenhouseMetric.AIR_TEMPERATURE, "11.10 12:00", 35.1f)),
            events = persistentListOf(GreenhouseEvent.OVERHEAT), measurementOrigin = MeasurementOrigin.SIMULATOR,
            zoneName = "QA bed", deviceName = "QA PC",
        )
        mapper.dashboard = initial
        viewModel
        assertEquals(GreenhouseViewState(isLoading = true, measurementOrigin = MeasurementOrigin.SIMULATOR), viewModel.state.value)
        awaitRequest().reply.complete(Result.success(remote))
        assertEquals(GreenhouseViewState(data = initial, measurementOrigin = MeasurementOrigin.SIMULATOR), awaitIdle())

        viewModel.onRefresh()
        assertEquals(GreenhouseViewState(isLoading = true, data = initial, measurementOrigin = MeasurementOrigin.SIMULATOR), viewModel.state.value)
        awaitRequest().reply.complete(Result.failure(BusinessException.BlockingException(null, key = "network.connection")))
        val previous = initial.copy(
            readings = persistentListOf(GreenhouseReadingUiModel(GreenhouseMetric.AIR_TEMPERATURE, "35.1", "11.10 12:00", SensorStatus.STALE)),
            events = persistentListOf(), isPreviousMeasurement = true,
        )
        assertEquals(GreenhouseViewState(data = previous, uiError = GreenhouseUIError.LOAD_FAILED,
            measurementOrigin = MeasurementOrigin.SIMULATOR), awaitIdle())
        assertEquals(initial.history, viewModel.state.value.data!!.history)

        viewModel.onRefresh()
        assertEquals(GreenhouseViewState(isLoading = true, data = previous, measurementOrigin = MeasurementOrigin.SIMULATOR), viewModel.state.value,
            "Pending retry must not relabel old values or clear the previous-measurement flag")
        val recovery = remote.copy(readings = listOf(SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 25.2,
            Instant.parse("2026-10-11T12:05:00Z"), SensorStatus.CURRENT)))
        val recovered = initial.copy(
            readings = persistentListOf(GreenhouseReadingUiModel(GreenhouseMetric.AIR_TEMPERATURE, "25.2", "11.10 12:05", SensorStatus.CURRENT)),
            events = persistentListOf(), isPreviousMeasurement = false,
        )
        mapper.dashboard = recovered
        awaitRequest().reply.complete(Result.success(recovery))
        assertEquals(GreenhouseViewState(data = recovered, measurementOrigin = MeasurementOrigin.SIMULATOR), awaitIdle())
        assertEquals(listOf(remote, recovery), mapper.snapshots)
        assertEquals(List(3) { GreenhouseScenario.NORMAL }, requests)
    }

    @Test
    fun `when no persistent cache is injected then new owner offline cold load remains blocking`() = withViewModel(
        measurementOrigin = MeasurementOrigin.SIMULATOR,
    ) {
        val time = Instant.parse("2026-10-11T12:00:00Z")
        val remote = GreenhouseSnapshot(
            listOf(SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 24.5, time, SensorStatus.CURRENT)),
            listOf(GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, time, 24.5)), null,
            measurementOrigin = MeasurementOrigin.SIMULATOR, zoneId = "zone-1", zoneName = "QA bed",
            deviceId = "simulator-1", deviceName = "QA PC",
        )
        val mapped = dashboard.copy(
            readings = persistentListOf(GreenhouseReadingUiModel(GreenhouseMetric.AIR_TEMPERATURE, "24.5", "11.10 12:00", SensorStatus.CURRENT)),
            history = persistentListOf(GreenhouseChartPointUiModel(GreenhouseMetric.AIR_TEMPERATURE, "11.10 12:00", 24.5f)),
            measurementOrigin = MeasurementOrigin.SIMULATOR, zoneName = "QA bed", deviceName = "QA PC",
        )
        mapper.dashboard = mapped
        viewModel
        awaitRequest().reply.complete(Result.success(remote))
        assertEquals(mapped, awaitIdle().data)
        viewModel.onUIEvent(GreenhouseUIEvent.OnMetricSelected(GreenhouseMetric.SOIL_MOISTURE))
        store.clear()
        runCurrent()

        // This fixture has no disk snapshot repository: saved selections alone cannot restore telemetry.
        val nextOwner = createNewOwner()
        assertEquals(GreenhouseViewState(isLoading = true, selectedMetric = GreenhouseMetric.SOIL_MOISTURE,
            measurementOrigin = MeasurementOrigin.SIMULATOR), nextOwner.state.value)
        awaitRequest().reply.complete(Result.failure(BusinessException.BlockingException(null, key = "network.connection")))
        val failed = withContext(Dispatchers.Default) { withTimeout(5_000) { nextOwner.state.first { !it.isLoading } } }
        assertEquals(GreenhouseViewState(selectedMetric = GreenhouseMetric.SOIL_MOISTURE,
            blockingError = GreenhouseUIError.LOAD_FAILED, measurementOrigin = MeasurementOrigin.SIMULATOR), failed)
        assertNull(failed.data, "Owner loss without an injected persistent cache must not synthesize telemetry")
        assertEquals(listOf(remote), mapper.snapshots)
        assertEquals(List(2) { GreenhouseScenario.NORMAL }, requests)
    }

    @Test
    fun `when cold loader returns persisted snapshot success then stale telemetry and warning replace skeleton without blocking`() = withViewModel(
        measurementOrigin = MeasurementOrigin.SIMULATOR, realMapping = true,
    ) {
        val time = Instant.parse("2026-10-11T12:00:00Z")
        val cached = GreenhouseSnapshot(
            readings = listOf(SensorReading(GreenhouseMetric.SOIL_MOISTURE, 0.0, time, SensorStatus.STALE),
                SensorReading(GreenhouseMetric.AIR_HUMIDITY, null, null, SensorStatus.ERROR)),
            history = listOf(GreenhouseSample(GreenhouseMetric.SOIL_MOISTURE, time, 0.0)), weather = null,
            measurementOrigin = MeasurementOrigin.SIMULATOR, zoneName = "Cached bed", deviceName = "Cached PC",
            isPreviousMeasurement = true, telemetryFailure = TelemetryFailure.CONNECTION,
        )
        viewModel
        assertEquals(GreenhouseViewState(isLoading = true, measurementOrigin = MeasurementOrigin.SIMULATOR), viewModel.state.value)
        awaitRequest().reply.complete(Result.success(cached))
        val expected = GreenhouseDashboardUiModel(
            readings = persistentListOf(GreenhouseReadingUiModel(GreenhouseMetric.SOIL_MOISTURE, "0.0", "11.10 12:00", SensorStatus.STALE),
                GreenhouseReadingUiModel(GreenhouseMetric.AIR_HUMIDITY, null, null, SensorStatus.ERROR)),
            history = persistentListOf(GreenhouseChartPointUiModel(GreenhouseMetric.SOIL_MOISTURE, "11.10 12:00", 0f, time.toEpochMilliseconds())),
            weatherTime = null, weatherTemperature = null, weatherHumidity = null, forecast = persistentListOf(), events = persistentListOf(),
            weatherSource = null, measurementOrigin = MeasurementOrigin.SIMULATOR, zoneName = "Cached bed", deviceName = "Cached PC", isPreviousMeasurement = true,
        )
        assertEquals(GreenhouseViewState(data = expected, uiError = GreenhouseUIError.CONNECTION_FAILED,
            measurementOrigin = MeasurementOrigin.SIMULATOR), awaitIdle())
        assertEquals(listOf(cached), mapper.snapshots)
        assertEquals(emptyList(), mapper.failures)
        assertEquals(listOf(GreenhouseScenario.NORMAL), requests)
    }

    @Test
    fun `when persisted cold snapshot retry fails then previous data survives until fresh recovery clears warning`() = withViewModel(
        measurementOrigin = MeasurementOrigin.SIMULATOR, realMapping = true,
    ) {
        val time = Instant.parse("2026-10-11T12:00:00Z")
        val cached = GreenhouseSnapshot(
            listOf(SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 35.1, time, SensorStatus.STALE)),
            listOf(GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, time, 35.1)), null,
            measurementOrigin = MeasurementOrigin.SIMULATOR, zoneName = "Cached bed", deviceName = "Cached PC",
            isPreviousMeasurement = true, telemetryFailure = TelemetryFailure.TIMEOUT,
        )
        viewModel
        awaitRequest().reply.complete(Result.success(cached))
        val initial = awaitIdle()
        assertEquals(GreenhouseUIError.TIMEOUT, initial.uiError)
        assertEquals(true, initial.data!!.isPreviousMeasurement)
        assertNull(initial.blockingError)
        val previous = initial.data

        viewModel.onRefresh()
        assertEquals(initial.copy(isLoading = true, uiError = null), viewModel.state.value)
        awaitRequest().reply.complete(Result.failure(BusinessException.BlockingException(null, key = "network.connection")))
        assertEquals(initial.copy(uiError = GreenhouseUIError.LOAD_FAILED), awaitIdle())
        assertEquals(previous, viewModel.state.value.data, "Failed retry must not relabel cached values as current")

        viewModel.onRefresh()
        assertEquals(initial.copy(isLoading = true, uiError = null), viewModel.state.value)
        val fresh = cached.copy(
            readings = listOf(SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 24.2, Instant.parse("2026-10-11T12:05:00Z"), SensorStatus.CURRENT)),
            isPreviousMeasurement = false, telemetryFailure = null,
        )
        awaitRequest().reply.complete(Result.success(fresh))
        assertEquals(GreenhouseViewState(data = previous.copy(
            readings = persistentListOf(GreenhouseReadingUiModel(GreenhouseMetric.AIR_TEMPERATURE, "24.2", "11.10 12:05", SensorStatus.CURRENT)),
            isPreviousMeasurement = false,
        ), measurementOrigin = MeasurementOrigin.SIMULATOR), awaitIdle())
        assertEquals(listOf(cached, fresh), mapper.snapshots)
        assertEquals(List(3) { GreenhouseScenario.NORMAL }, requests)
    }

    @Test
    fun `when older disk result follows newer visible telemetry then values times and chart survive until fresh recovery`() = withViewModel(
        savedValues = mapOf("greenhouse.metric" to "SOIL_MOISTURE"),
        measurementOrigin = MeasurementOrigin.SIMULATOR, realMapping = true,
    ) {
        val newerTime = Instant.parse("2026-10-11T12:05:00Z")
        val olderTime = Instant.parse("2026-10-11T11:00:00Z")
        val newer = GreenhouseSnapshot(
            readings = listOf(
                SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 35.1, newerTime, SensorStatus.CURRENT),
                SensorReading(GreenhouseMetric.SOIL_MOISTURE, 0.0, newerTime, SensorStatus.CURRENT),
                SensorReading(GreenhouseMetric.AIR_HUMIDITY, null, newerTime, SensorStatus.ERROR),
                SensorReading(GreenhouseMetric.SOIL_TEMPERATURE, null, null, SensorStatus.NOT_INSTALLED),
            ),
            history = listOf(GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, newerTime, 35.1),
                GreenhouseSample(GreenhouseMetric.SOIL_MOISTURE, newerTime, 0.0)), weather = null,
            events = listOf(GreenhouseEvent.OVERHEAT, GreenhouseEvent.DRY_SOIL),
            measurementOrigin = MeasurementOrigin.SIMULATOR, zoneName = "Newer bed", deviceName = "Newer PC",
        )
        val initialData = GreenhouseDashboardUiModel(
            readings = persistentListOf(
                GreenhouseReadingUiModel(GreenhouseMetric.AIR_TEMPERATURE, "35.1", "11.10 12:05", SensorStatus.CURRENT),
                GreenhouseReadingUiModel(GreenhouseMetric.SOIL_MOISTURE, "0.0", "11.10 12:05", SensorStatus.CURRENT),
                GreenhouseReadingUiModel(GreenhouseMetric.AIR_HUMIDITY, null, "11.10 12:05", SensorStatus.ERROR),
                GreenhouseReadingUiModel(GreenhouseMetric.SOIL_TEMPERATURE, null, null, SensorStatus.NOT_INSTALLED),
            ),
            history = persistentListOf(GreenhouseChartPointUiModel(GreenhouseMetric.AIR_TEMPERATURE, "11.10 12:05", 35.1f, newerTime.toEpochMilliseconds()),
                GreenhouseChartPointUiModel(GreenhouseMetric.SOIL_MOISTURE, "11.10 12:05", 0f, newerTime.toEpochMilliseconds())),
            weatherTime = null, weatherTemperature = null, weatherHumidity = null, weatherSource = null,
            forecast = persistentListOf(), events = persistentListOf(GreenhouseEvent.OVERHEAT, GreenhouseEvent.DRY_SOIL),
            measurementOrigin = MeasurementOrigin.SIMULATOR, zoneName = "Newer bed", deviceName = "Newer PC",
        )
        val initial = GreenhouseViewState(selectedMetric = GreenhouseMetric.SOIL_MOISTURE,
            data = initialData, measurementOrigin = MeasurementOrigin.SIMULATOR)
        viewModel
        awaitRequest().reply.complete(Result.success(newer))
        assertEquals(initial, awaitIdle())

        // A successful fetch can remain visible even if its optional disk write failed.
        // The next failed fetch may therefore return an older durable frame as Result.success.
        val olderDisk = newer.copy(
            readings = listOf(SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 17.2, olderTime, SensorStatus.STALE),
                SensorReading(GreenhouseMetric.SOIL_MOISTURE, 99.3, olderTime, SensorStatus.STALE)),
            history = listOf(GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, olderTime, 17.2)),
            events = emptyList(), zoneName = "Older bed", deviceName = "Older PC",
            isPreviousMeasurement = true, telemetryFailure = TelemetryFailure.TIMEOUT,
        )
        val previousData = initialData.copy(
            readings = persistentListOf(initialData.readings[0].copy(status = SensorStatus.STALE),
                initialData.readings[1].copy(status = SensorStatus.STALE), initialData.readings[2], initialData.readings[3]),
            events = persistentListOf(), isPreviousMeasurement = true,
        )
        val previous = initial.copy(data = previousData, uiError = GreenhouseUIError.TIMEOUT)
        viewModel.onRefresh()
        assertEquals(initial.copy(isLoading = true), viewModel.state.value)
        awaitRequest().reply.complete(Result.success(olderDisk))
        assertEquals(previous, awaitIdle())
        assertEquals(listOf(newer), mapper.snapshots, "Older durable values must not reach the data mapper when visible telemetry exists")

        viewModel.onRefresh()
        assertEquals(previous.copy(isLoading = true, uiError = null), viewModel.state.value)
        awaitRequest().reply.complete(Result.success(olderDisk.copy(telemetryFailure = TelemetryFailure.SERVICE)))
        assertEquals(previous.copy(uiError = GreenhouseUIError.SERVER_FAILED), awaitIdle(),
            "Repeated disk-success fallback must retain the newer values and previous flag while updating the warning")

        viewModel.onRefresh()
        assertEquals(previous.copy(isLoading = true, uiError = null), viewModel.state.value)
        val recoveryTime = Instant.parse("2026-10-11T12:10:00Z")
        val recoveredReading = SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 24.2, recoveryTime, SensorStatus.CURRENT)
        val recoveredHistory = listOf(GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, recoveryTime, 24.2))
        val recovery = newer.copy(readings = listOf(recoveredReading), history = recoveredHistory, events = emptyList())
        awaitRequest().reply.complete(Result.success(recovery))
        assertEquals(initial.copy(data = initialData.copy(
            readings = persistentListOf(GreenhouseReadingUiModel(GreenhouseMetric.AIR_TEMPERATURE, "24.2", "11.10 12:10", SensorStatus.CURRENT)),
            history = persistentListOf(GreenhouseChartPointUiModel(GreenhouseMetric.AIR_TEMPERATURE, "11.10 12:10", 24.2f, recoveryTime.toEpochMilliseconds())),
            events = persistentListOf(), isPreviousMeasurement = false,
        )), awaitIdle())
        assertEquals(listOf(newer, recovery), mapper.snapshots)
        assertEquals(emptyList(), mapper.failures, "Cached successes carry typed telemetry warnings, not failed Result mapping")
        assertEquals(List(4) { GreenhouseScenario.NORMAL }, requests)
    }

    @Test
    fun `when notification opens during initial load then one fresh reload waits for current load`() = withViewModel {
        viewModel
        val initial = awaitRequest()
        viewModel.onNotificationRequested()
        viewModel.onNotificationRequested()
        assertEquals(listOf(GreenhouseScenario.NORMAL), requests)
        assertEquals(true, viewModel.state.value.notificationRefreshPending)
        initial.reply.complete(Result.success(snapshot))
        val fresh = awaitRequest()
        assertEquals(List(2) { GreenhouseScenario.NORMAL }, requests)
        assertEquals(GreenhouseViewState(isLoading = true, data = dashboard), viewModel.state.value)
        fresh.reply.complete(Result.success(snapshot))
        assertEquals(GreenhouseViewState(data = dashboard), awaitIdle())
        assertEquals(listOf(snapshot, snapshot), mapper.snapshots)
    }

    @Test
    fun `when notification opens an idle screen then refresh starts without overwriting usable content`() = withViewModel {
        finishInitialLoad()
        viewModel.onNotificationRequested()
        assertEquals(GreenhouseViewState(isLoading = true, data = dashboard), viewModel.state.value)
        awaitRequest().reply.complete(Result.success(snapshot))
        assertEquals(GreenhouseViewState(data = dashboard), awaitIdle())
        assertEquals(List(2) { GreenhouseScenario.NORMAL }, requests)
    }

    @Test
    fun `when saved week exists then initial request and dashboard use restored period`() = withViewModel(
        savedValues = mapOf("greenhouse.history.period" to "WEEK"),
    ) {
        mapper.dashboard = dashboard.copy(historyPeriod = GreenhouseHistoryPeriod.WEEK)
        viewModel
        val request = awaitRequest()
        assertEquals(listOf(LoadGreenhouseParams(GreenhouseScenario.NORMAL,GreenhouseHistoryPeriod.WEEK)),loadParams)
        request.reply.complete(Result.success(snapshot.copy(historyPeriod=GreenhouseHistoryPeriod.WEEK)))
        assertEquals(GreenhouseViewState(data=mapper.dashboard,historyPeriod=GreenhouseHistoryPeriod.WEEK),awaitIdle())
    }

    @Test
    fun `when week selected then reload keeps sensor content and failed period request restores displayed day`() = withViewModel {
        finishInitialLoad()
        viewModel.onUIEvent(GreenhouseUIEvent.OnHistoryPeriodSelected(GreenhouseHistoryPeriod.WEEK))
        assertEquals(GreenhouseViewState(isLoading=true,data=dashboard,historyPeriod=GreenhouseHistoryPeriod.WEEK),viewModel.state.value)
        val weekly = awaitRequest()
        assertEquals(listOf(LoadGreenhouseParams(GreenhouseScenario.NORMAL),LoadGreenhouseParams(GreenhouseScenario.NORMAL,GreenhouseHistoryPeriod.WEEK)),loadParams)
        viewModel.onUIEvent(GreenhouseUIEvent.OnHistoryPeriodSelected(GreenhouseHistoryPeriod.DAY))
        assertEquals(GreenhouseHistoryPeriod.WEEK,viewModel.state.value.historyPeriod,"In-flight selection must not relabel old history")
        weekly.reply.complete(Result.failure(IllegalStateException("week unavailable")))
        assertEquals(GreenhouseViewState(data=dashboard.copy(isPreviousMeasurement=true),uiError=GreenhouseUIError.LOAD_FAILED),awaitIdle())
        assertEquals("DAY",saved.get<String>("greenhouse.history.period"))
    }

    @Test
    fun `when weekly cached success follows fresher day then chart switches without downgrading visible readings`() = withViewModel {
        val newerReading = GreenhouseReadingUiModel(GreenhouseMetric.AIR_TEMPERATURE,"35.1","15.10 12:05",SensorStatus.CURRENT)
        mapper.dashboard = dashboard.copy(readings=persistentListOf(newerReading))
        finishInitialLoad()
        viewModel.onUIEvent(GreenhouseUIEvent.OnHistoryPeriodSelected(GreenhouseHistoryPeriod.WEEK))
        val request = awaitRequest()
        val weekly = dashboard.copy(historyPeriod=GreenhouseHistoryPeriod.WEEK,isPreviousMeasurement=true,
            readings=persistentListOf(newerReading.copy(value="20.0",measuredAt="14.10 11:00",status=SensorStatus.STALE)),
            history=persistentListOf(GreenhouseChartPointUiModel(GreenhouseMetric.AIR_TEMPERATURE,"09.10 12:00",18.0f)))
        mapper.dashboard = weekly
        request.reply.complete(Result.success(snapshot.copy(historyPeriod=GreenhouseHistoryPeriod.WEEK,isPreviousMeasurement=true,telemetryFailure=TelemetryFailure.CONNECTION)))
        val result=awaitIdle()
        assertEquals(GreenhouseHistoryPeriod.WEEK,result.historyPeriod)
        assertEquals(weekly.copy(readings=persistentListOf(newerReading.copy(status=SensorStatus.STALE))),result.data)
        assertEquals(GreenhouseUIError.CONNECTION_FAILED,result.uiError)
        assertEquals("WEEK",saved.get<String>("greenhouse.history.period"))
    }

    private fun withViewModel(savedValues: Map<String, Any?> = emptyMap(), measurementOrigin: MeasurementOrigin = MeasurementOrigin.DEMO,
        realMapping: Boolean = false,
        block: suspend Fixture.() -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val fixture = Fixture(this, savedValues, measurementOrigin, realMapping)
        try {
            fixture.block()
        } finally {
            fixture.store.clear()
            fixture.releaseHeldReplies()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `when location is granted then old weather clears immediately and successful locator forces fresh load`() = withViewModel {
        val before = dashboard.copy(
            readings = persistentListOf(GreenhouseReadingUiModel(GreenhouseMetric.SOIL_MOISTURE, "42.0", "old time", SensorStatus.CURRENT)),
            weatherSource = WeatherDataSource.OPENWEATHER, weatherFailure = WeatherFailure.NETWORK,
            weatherLocation = "Old", weatherApiLocation = "Old API", weatherLatitude = "12.30000", weatherLongitude = "45.60000", weatherFetchedAt = "old fetched",
            forecast = persistentListOf(GreenhouseForecastUiModel("old forecast", "19.0", 50)),
        )
        mapper.dashboard = before
        finishInitialLoad()
        viewModel.onLocationPermission(true)
        assertEquals(GreenhouseViewState(data = clearWeather(before), locationStatus = GreenhouseLocationStatus.LOCATING), viewModel.state.value)
        val location = awaitLocationRequest()
        assertEquals(true, location.granted)
        location.reply.complete(Result.success(WeatherLocation(-23.4, 67.8)))
        val reload = awaitRequest()
        assertEquals(GreenhouseScenario.NORMAL, reload.scenario)
        assertEquals(GreenhouseLocationStatus.READY, viewModel.state.value.locationStatus)
        mapper.dashboard = before.copy(weatherFailure = null, weatherLatitude = "-23.40000", weatherLongitude = "67.80000")
        reload.reply.complete(Result.success(snapshot))
        assertEquals(GreenhouseViewState(data = mapper.dashboard, locationStatus = GreenhouseLocationStatus.READY), awaitIdle())
        assertEquals(listOf(true), locationRequests)
        assertEquals(List(2) { GreenhouseScenario.NORMAL }, requests)
    }

    @Test
    fun `when permission is denied then locator receives false and refreshed sensor data survives missing weather`() = withViewModel {
        finishInitialLoad()
        viewModel.onLocationPermission(false)
        assertEquals(GreenhouseViewState(data = clearWeather(dashboard), locationStatus = GreenhouseLocationStatus.PERMISSION_DENIED), viewModel.state.value)
        val location = awaitLocationRequest()
        assertEquals(false, location.granted)
        location.reply.complete(Result.success(null))
        val reload = awaitRequest()
        val noWeather = snapshot.copy(weather = null, weatherFailure = WeatherFailure.NOT_CONFIGURED,
            readings = listOf(SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 24.1, Instant.parse("2026-10-07T12:00:00Z"), SensorStatus.CURRENT)))
        mapper.dashboard = clearWeather(dashboard).copy(weatherFailure = WeatherFailure.NOT_CONFIGURED,
            readings = persistentListOf(GreenhouseReadingUiModel(GreenhouseMetric.AIR_TEMPERATURE, "24.1", "07.10 12:00", SensorStatus.CURRENT)))
        reload.reply.complete(Result.success(noWeather))
        assertEquals(GreenhouseViewState(data = mapper.dashboard, locationStatus = GreenhouseLocationStatus.PERMISSION_DENIED), awaitIdle())
        assertEquals(listOf(snapshot, noWeather), mapper.snapshots)
        assertEquals(listOf(false), locationRequests)
        assertEquals(emptyList(), mapper.failures)
    }

    @Test
    fun `when locator returns failure then unavailable status is shown and sensor refresh still runs`() = withViewModel {
        finishInitialLoad()
        viewModel.onLocationPermission(true)
        awaitLocationRequest().reply.complete(Result.failure(IllegalStateException("fixture GPS unavailable")))
        val reload = awaitRequest()
        assertEquals(GreenhouseLocationStatus.UNAVAILABLE, viewModel.state.value.locationStatus)
        reload.reply.complete(Result.success(snapshot))
        assertEquals(GreenhouseViewState(data = dashboard, locationStatus = GreenhouseLocationStatus.UNAVAILABLE), awaitIdle())
        assertEquals(listOf(true), locationRequests)
        assertEquals(List(2) { GreenhouseScenario.NORMAL }, requests)
        assertEquals(emptyList(), mapper.failures)
    }

    @Test
    fun `when locator throws then unavailable status replaces locating and sensor reload is not skipped`() = withViewModel {
        finishInitialLoad()
        locationExecuteFailure = IllegalArgumentException("fixture location throw")
        viewModel.onLocationPermission(true)
        awaitRequest().reply.complete(Result.success(snapshot))
        assertEquals(GreenhouseViewState(data = dashboard, locationStatus = GreenhouseLocationStatus.UNAVAILABLE), awaitIdle())
        assertEquals(listOf(true), locationRequests)
        assertEquals(emptyList(), mapper.failures)
    }

    @Test
    fun `when permission restarts a loading refresh then cancelled late success cannot overwrite new data`() = withViewModel {
        swallowLoadCancellation = true
        viewModel
        val old = awaitRequest()
        viewModel.onLocationPermission(false)
        runCurrent()
        assertEquals(true, old.job.isCancelled)
        awaitLocationRequest().reply.complete(Result.success(null))
        val fresh = awaitRequest()
        val latest = snapshot.copy(weather = null, weatherFailure = WeatherFailure.NOT_CONFIGURED)
        mapper.dashboard = clearWeather(dashboard).copy(weatherFailure = WeatherFailure.NOT_CONFIGURED)
        fresh.reply.complete(Result.success(latest))
        val expected = awaitIdle()
        old.reply.complete(Result.success(snapshot))
        runCurrent()
        assertEquals(expected, viewModel.state.value)
        assertEquals(GreenhouseLocationStatus.PERMISSION_DENIED, expected.locationStatus)
        assertEquals(listOf(latest), mapper.snapshots, "Cancelled payload must never reach mapper")
        assertEquals(emptyList(), mapper.failures)
    }

    @Test
    fun `when newer denial cancels pending grant then late grant cannot mark ready or trigger another reload`() = withViewModel {
        finishInitialLoad()
        swallowLocationCancellation = true
        viewModel.onLocationPermission(true)
        val grant = awaitLocationRequest()
        viewModel.onLocationPermission(false)
        val denial = awaitLocationRequest()
        assertEquals(true, grant.job.isCancelled)
        assertEquals(false, denial.granted)
        denial.reply.complete(Result.success(null))
        awaitRequest().reply.complete(Result.success(snapshot))
        val expected = awaitIdle()
        grant.reply.complete(Result.success(WeatherLocation(-23.4, 67.8)))
        runCurrent()
        assertEquals(expected, viewModel.state.value)
        assertEquals(GreenhouseLocationStatus.PERMISSION_DENIED, expected.locationStatus)
        assertEquals(listOf(true, false), locationRequests)
        assertEquals(List(2) { GreenhouseScenario.NORMAL }, requests)
        assertEquals(emptyList(), mapper.failures)
    }

    @Test
    fun `when owner is cleared during location lookup then cancellation does not become error or restart load`() = withViewModel {
        finishInitialLoad()
        viewModel.onLocationPermission(true)
        val pendingLocation = awaitLocationRequest()
        store.clear(); runCurrent()
        assertEquals(true, pendingLocation.job.isCancelled)
        pendingLocation.reply.complete(Result.success(WeatherLocation(-23.4, 67.8)))
        runCurrent()
        assertEquals(GreenhouseLocationStatus.LOCATING, viewModel.state.value.locationStatus)
        assertEquals(listOf(GreenhouseScenario.NORMAL), requests)
        assertEquals(emptyList(), mapper.failures)
    }

    private fun clearWeather(data: GreenhouseDashboardUiModel) = data.copy(weatherSource = null, weatherFailure = null,
        weatherLocation = null, weatherApiLocation = null, weatherLatitude = null, weatherLongitude = null, weatherFetchedAt = null,
        weatherTime = null, weatherTemperature = null, weatherHumidity = null, forecast = persistentListOf())

    private class Fixture(private val scope: TestScope, savedValues: Map<String, Any?>, private val measurementOrigin: MeasurementOrigin,
        realMapping: Boolean) {
        val saved = SavedStateHandle(savedValues)
        val store = ViewModelStore()
        val requests = mutableListOf<GreenhouseScenario>()
        val loadParams = mutableListOf<LoadGreenhouseParams>()
        private val pending = Channel<Request>(Channel.UNLIMITED)
        private val pendingLocations = Channel<LocationRequest>(Channel.UNLIMITED)
        private val outstandingReplies = mutableListOf<CompletableDeferred<*>>()
        val locationRequests = mutableListOf<Boolean>()
        val snapshot = GreenhouseSnapshot(emptyList(), emptyList(), WeatherOverview(Instant.parse("2026-10-07T12:00:00Z"), 23.4, 61.2, emptyList()))
        val dashboard = GreenhouseDashboardUiModel(persistentListOf(), persistentListOf(), "07.10 12:00", "mapped-temperature", "mapped-humidity", persistentListOf(), persistentListOf())
        val mapper = RecordingMapper(dashboard, realMapping)
        var resolutionFailure: Throwable? = null
        var executeFailure: Throwable? = null
        var locationExecuteFailure: Throwable? = null
        var swallowLoadCancellation = false
        var swallowLocationCancellation = false
        private val loader = object : UseCase<LoadGreenhouseParams, GreenhouseSnapshot> {
            override suspend fun execute(param: LoadGreenhouseParams): Result<GreenhouseSnapshot> {
                loadParams += param
                requests += param.scenario
                executeFailure?.let { throw it }
                val request = Request(param.scenario, currentCoroutineContext()[Job]!!)
                outstandingReplies += request.reply
                pending.send(request)
                return try { request.reply.await() } catch (cancelled: CancellationException) {
                    if (!swallowLoadCancellation) throw cancelled
                    withContext(NonCancellable) { request.reply.await() }
                }
            }
        }
        private val useCases = object : GreenhouseUseCases {
            override val locate = object : UseCase<Boolean, WeatherLocation?> {
                override suspend fun execute(param: Boolean): Result<WeatherLocation?> {
                    locationRequests += param
                    locationExecuteFailure?.let { throw it }
                    val request = LocationRequest(param, currentCoroutineContext()[Job]!!)
                    outstandingReplies += request.reply
                    pendingLocations.send(request)
                    return try { request.reply.await() } catch (cancelled: CancellationException) {
                        if (!swallowLocationCancellation) throw cancelled
                        withContext(NonCancellable) { request.reply.await() }
                    }
                }
            }
            override val load: UseCase<LoadGreenhouseParams, GreenhouseSnapshot>
                get() {
                    resolutionFailure?.let { throw it }
                    return loader
                }
        }
        val viewModel by lazy {
            GreenhouseViewModel(useCases, mapper, saved, measurementOrigin).also { store.put("greenhouse-test", it) }
        }

        fun createNewOwner(): GreenhouseViewModel = GreenhouseViewModel(useCases, mapper, saved, measurementOrigin)
            .also { store.put("replacement-greenhouse-test", it) }

        // Timeouts run on a real dispatcher, not virtual test time: Default's DI hop
        // must be allowed to return while runTest drives the controlled Main scheduler.
        suspend fun awaitRequest(): Request = withContext(Dispatchers.Default) {
            withTimeout(5_000) { pending.receive() }
        }

        suspend fun awaitIdle(): GreenhouseViewState = withContext(Dispatchers.Default) {
            withTimeout(5_000) { viewModel.state.first { !it.isLoading } }
        }

        suspend fun awaitLocationRequest(): LocationRequest = withContext(Dispatchers.Default) {
            withTimeout(5_000) { pendingLocations.receive() }
        }

        suspend fun finishInitialLoad() {
            viewModel
            awaitRequest().reply.complete(Result.success(snapshot))
            awaitIdle()
        }

        fun runCurrent() = scope.runCurrent()
        fun releaseHeldReplies() { outstandingReplies.forEach { it.cancel() } }

        fun assertMappedFailure(failure: Throwable) {
            assertEquals(1, mapper.failures.size)
            val actual = mapper.failures.single()
            assertEquals(failure::class, actual::class)
            assertEquals(failure.message, actual.message)
            // withContext's stack-trace recovery may wrap a copy around the original.
            assertSame(failure, actual.cause ?: actual)
        }
    }

    private class Request(val scenario: GreenhouseScenario, val job: Job) {
        val reply = CompletableDeferred<Result<GreenhouseSnapshot>>()
    }

    private class LocationRequest(val granted: Boolean, val job: Job) {
        val reply = CompletableDeferred<Result<WeatherLocation?>>()
    }

    private class RecordingMapper(var dashboard: GreenhouseDashboardUiModel, private val realMapping: Boolean) : GreenhouseUiMapper {
        val snapshots = mutableListOf<GreenhouseSnapshot>()
        val failures = mutableListOf<Throwable>()
        override fun map(snapshot: GreenhouseSnapshot): GreenhouseDashboardUiModel {
            snapshots += snapshot
            return if (realMapping) GreenhouseUiMapperImpl(TimeZone.UTC).map(snapshot) else dashboard
        }
        override fun mapError(failure: Throwable): GreenhouseUIError {
            failures += failure
            return GreenhouseUIError.LOAD_FAILED
        }
        override fun mapTelemetryError(failure: TelemetryFailure): GreenhouseUIError =
            GreenhouseUiMapperImpl().mapTelemetryError(failure)
    }
}
