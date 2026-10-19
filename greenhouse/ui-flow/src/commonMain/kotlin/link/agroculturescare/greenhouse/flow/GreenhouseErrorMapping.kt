package link.agroculturescare.greenhouse.flow

import link.agroculturescare.error.UIError
import link.agroculturescare.error.toLoadUIError
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import link.agroculturescare.greenhouse.model.SensorStatus

internal fun GreenhouseViewState.withLoadFailure(failure: Throwable, mapper: GreenhouseUiMapper): GreenhouseViewState {
    val error = mapper.mapError(failure)
    return when (failure.toLoadUIError(hasContent = data != null)) {
        is UIError.Blocking -> copy(isLoading = false, blockingError = error, uiError = null)
        is UIError.Warning -> copy(isLoading = false, uiError = error, blockingError = null,
            data = data?.asPreviousMeasurements())
    }
}

internal fun GreenhouseDashboardUiModel.asPreviousMeasurements() = copy(
    isPreviousMeasurement = true, events = persistentListOf(), serverEvents = persistentListOf(),
    connectionStatus = null,
    readings = readings.map { reading ->
        if (reading.status == SensorStatus.CURRENT) reading.copy(status = SensorStatus.STALE) else reading
    }.toImmutableList(),
)
