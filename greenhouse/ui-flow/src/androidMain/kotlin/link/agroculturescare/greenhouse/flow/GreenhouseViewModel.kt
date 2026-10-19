package link.agroculturescare.greenhouse.flow

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import link.agroculturescare.greenhouse.model.GreenhouseMetric
import link.agroculturescare.greenhouse.model.GreenhouseScenario
import link.agroculturescare.greenhouse.model.GreenhouseUseCases
import link.agroculturescare.greenhouse.model.MeasurementOrigin
import link.agroculturescare.greenhouse.model.GreenhousePushUseCases
import link.agroculturescare.greenhouse.model.GreenhouseHistoryPeriod
import link.agroculturescare.greenhouse.model.LoadGreenhouseParams
import link.agroculturescare.greenhouse.model.SiteAccessUseCases
import kotlin.coroutines.coroutineContext

class GreenhouseViewModel(
    private val useCases: GreenhouseUseCases,
    private val uiMapper: GreenhouseUiMapper,
    private val saved: SavedStateHandle,
    private val measurementOrigin: MeasurementOrigin = MeasurementOrigin.DEMO,
    private val pushUseCases: GreenhousePushUseCases? = null,
    private val pushUiMapper: PushUiMapper = PushUiMapperImpl(),
    private val accessUseCases: SiteAccessUseCases? = null,
    private val accessUiMapper: SiteAccessUiMapper = SiteAccessUiMapperImpl(),
) : ViewModel() {
    val state = MutableStateFlow(GreenhouseViewState(
        measurementOrigin = measurementOrigin,
        hasAccessEnrollment = accessUseCases != null,
        historyPeriod = GreenhouseHistoryPeriod.entries.firstOrNull { it.name == saved.get<String>(PERIOD_KEY) }
            ?: GreenhouseHistoryPeriod.DAY,
        scenario = GreenhouseScenario.entries.firstOrNull { it.name == saved.get<String>(SCENARIO_KEY) }
            ?: GreenhouseScenario.NORMAL,
        selectedMetric = GreenhouseMetric.entries.firstOrNull { it.name == saved.get<String>(METRIC_KEY) }
            ?: GreenhouseMetric.AIR_TEMPERATURE,
    ))

    private var locationJob: Job? = null
    private var refreshJob: Job? = null
    private val push = GreenhousePushDelegate(state, viewModelScope, pushUseCases, pushUiMapper)
    private val access = GreenhouseAccessDelegate(state, viewModelScope, accessUseCases, accessUiMapper) {
        refresh(restart = true)
        push.onStatusRefresh()
    }
    init { onRefresh(); push.onStatusRefresh() }
    fun onBeginPushPermission() = push.onBeginPermissionRequest()
    fun onPushPermission(granted: Boolean) = push.onPermissionResult(granted)
    fun onPushStatusRefresh() { push.onStatusRefresh(); access.onStatusRefresh() }
    fun onNotificationRequested() {
        state.update { it.copy(notificationRefreshPending = true) }
        drainNotificationRefresh()
    }
    private fun drainNotificationRefresh() {
        val previous = state.getAndUpdate {
            if (it.notificationRefreshPending && !it.isLoading) it.copy(notificationRefreshPending = false) else it
        }
        if (previous.notificationRefreshPending && !previous.isLoading) onRefresh()
    }

    fun onUIEvent(event: GreenhouseUIEvent) {
        when (event) {
            GreenhouseUIEvent.OnRefresh -> onRefresh()
            GreenhouseUIEvent.OnRequestLocation -> Unit // Runtime permission is owned by the EntryPoint.
            GreenhouseUIEvent.OnEnablePush -> Unit // Root permission launcher is owned by the EntryPoint.
            GreenhouseUIEvent.OnDisablePush -> push.onDisable()
            GreenhouseUIEvent.OnPairSite -> access.onPair()
            is GreenhouseUIEvent.OnAccessCodeChanged -> access.onCodeChanged(event.code)
            is GreenhouseUIEvent.OnPairingCodeChanged -> push.onCodeChanged(event.code)
            is GreenhouseUIEvent.OnHistoryPeriodSelected -> {
                if (state.value.isLoading || event.period == state.value.historyPeriod) return
                saved[PERIOD_KEY] = event.period.name
                state.update { it.copy(historyPeriod = event.period) }
                onRefresh()
            }
            is GreenhouseUIEvent.OnMetricSelected -> {
                saved[METRIC_KEY] = event.metric.name
                state.update { it.copy(selectedMetric = event.metric) }
            }
            is GreenhouseUIEvent.OnScenarioSelected -> {
                if (state.value.isLoading || event.scenario == state.value.scenario) return
                saved[SCENARIO_KEY] = event.scenario.name
                // Do not display values from the previous scenario as the newly selected scenario.
                state.update { it.copy(scenario = event.scenario, data = null) }
                onRefresh()
            }
        }
    }

    fun onLocationPermission(granted: Boolean) {
        locationJob?.cancel()
        refreshJob?.cancel()
        state.update { it.copy(isLoading = false,
            locationStatus = if (granted) GreenhouseLocationStatus.LOCATING else GreenhouseLocationStatus.PERMISSION_DENIED,
            data = it.data?.copy(weatherSource = null, weatherFailure = null, weatherLocation = null,
                weatherApiLocation = null, weatherLatitude = null, weatherLongitude = null, weatherFetchedAt = null,
                weatherTime = null, weatherTemperature = null, weatherHumidity = null, forecast = persistentListOf())) }
        locationJob = viewModelScope.launch {
            try {
                val locator = withContext(Dispatchers.Default) { useCases.locate }
                val result = locator.execute(granted)
                coroutineContext.ensureActive()
                result.onSuccess {
                    state.update { it.copy(locationStatus = if (granted) GreenhouseLocationStatus.READY else GreenhouseLocationStatus.PERMISSION_DENIED) }
                    refresh(restart = true)
                }.onFailure {
                    state.update { it.copy(locationStatus = GreenhouseLocationStatus.UNAVAILABLE) }
                    refresh(restart = true)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                coroutineContext.ensureActive()
                state.update { it.copy(locationStatus = GreenhouseLocationStatus.UNAVAILABLE) }
                refresh(restart = true)
            }
        }
    }

    fun onRefresh() {
        push.onStatusRefresh()
        access.onStatusRefresh()
        refresh(restart = false)
    }

    private fun refresh(restart: Boolean) {
        if (state.value.isLoading && !restart) return
        if (restart) refreshJob?.cancel()
        val scenario = state.value.scenario
        val period = state.value.historyPeriod
        state.update { it.copy(isLoading = true, uiError = null, blockingError = null) }
        refreshJob = viewModelScope.launch {
            try {
                val loader = withContext(Dispatchers.Default) { useCases.load }
                val result = loader.execute(LoadGreenhouseParams(scenario, period))
                coroutineContext.ensureActive()
                result.onSuccess { snapshot ->
                    state.update { it.copy(isLoading = false,
                        // A failed disk write must not let an older disk frame replace newer visible readings.
                        data = if (snapshot.isPreviousMeasurement && snapshot.telemetryFailure != null && it.data != null) {
                            val previous = it.data.asPreviousMeasurements()
                            if (previous.historyPeriod == snapshot.historyPeriod) previous
                            else uiMapper.map(snapshot).copy(readings = previous.readings)
                        } else uiMapper.map(snapshot),
                        uiError = snapshot.telemetryFailure?.let(uiMapper::mapTelemetryError), blockingError = null) }
                }.onFailure { failure ->
                    state.update { it.withLoadFailure(failure, uiMapper) }
                    restoreVisiblePeriod()
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                coroutineContext.ensureActive()
                state.update { it.withLoadFailure(failure, uiMapper) }
                restoreVisiblePeriod()
            }
            finally { access.onStatusRefresh(); drainNotificationRefresh() }
        }
    }

    private fun restoreVisiblePeriod() {
        state.update { it.copy(historyPeriod = it.data?.historyPeriod ?: it.historyPeriod) }
        saved[PERIOD_KEY] = state.value.historyPeriod.name
    }

    private companion object {
        const val SCENARIO_KEY = "greenhouse.scenario"
        const val METRIC_KEY = "greenhouse.metric"
        const val PERIOD_KEY = "greenhouse.history.period"
    }
}
