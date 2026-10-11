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
        assertEquals(GreenhouseViewState(data = dashboard, uiError = GreenhouseUIError.LOAD_FAILED), awaitIdle())
        assertMappedFailure(failure)

        viewModel.onUIEvent(GreenhouseUIEvent.OnRefresh)
        assertEquals(GreenhouseViewState(isLoading = true, data = dashboard), viewModel.state.value)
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
        assertEquals(GreenhouseViewState(data = dashboard, uiError = GreenhouseUIError.LOAD_FAILED), awaitIdle())
        assertEquals(listOf(snapshot), mapper.snapshots)
    }

    private fun withViewModel(savedValues: Map<String, Any?> = emptyMap(), block: suspend Fixture.() -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val fixture = Fixture(this, savedValues)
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

    private class Fixture(private val scope: TestScope, savedValues: Map<String, Any?>) {
        val saved = SavedStateHandle(savedValues)
        val store = ViewModelStore()
        val requests = mutableListOf<GreenhouseScenario>()
        private val pending = Channel<Request>(Channel.UNLIMITED)
        private val pendingLocations = Channel<LocationRequest>(Channel.UNLIMITED)
        private val outstandingReplies = mutableListOf<CompletableDeferred<*>>()
        val locationRequests = mutableListOf<Boolean>()
        val snapshot = GreenhouseSnapshot(emptyList(), emptyList(), WeatherOverview(Instant.parse("2026-10-07T12:00:00Z"), 23.4, 61.2, emptyList()))
        val dashboard = GreenhouseDashboardUiModel(persistentListOf(), persistentListOf(), "07.10 12:00", "mapped-temperature", "mapped-humidity", persistentListOf(), persistentListOf())
        val mapper = RecordingMapper(dashboard)
        var resolutionFailure: Throwable? = null
        var executeFailure: Throwable? = null
        var locationExecuteFailure: Throwable? = null
        var swallowLoadCancellation = false
        var swallowLocationCancellation = false
        private val loader = object : UseCase<GreenhouseScenario, GreenhouseSnapshot> {
            override suspend fun execute(param: GreenhouseScenario): Result<GreenhouseSnapshot> {
                requests += param
                executeFailure?.let { throw it }
                val request = Request(param, currentCoroutineContext()[Job]!!)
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
            override val load: UseCase<GreenhouseScenario, GreenhouseSnapshot>
                get() {
                    resolutionFailure?.let { throw it }
                    return loader
                }
        }
        val viewModel by lazy {
            GreenhouseViewModel(useCases, mapper, saved).also { store.put("greenhouse-test", it) }
        }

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

    private class RecordingMapper(var dashboard: GreenhouseDashboardUiModel) : GreenhouseUiMapper {
        val snapshots = mutableListOf<GreenhouseSnapshot>()
        val failures = mutableListOf<Throwable>()
        override fun map(snapshot: GreenhouseSnapshot): GreenhouseDashboardUiModel {
            snapshots += snapshot
            return dashboard
        }
        override fun mapError(failure: Throwable): GreenhouseUIError {
            failures += failure
            return GreenhouseUIError.LOAD_FAILED
        }
    }
}
