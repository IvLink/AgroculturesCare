package link.agroculturescare.greenhouse.flow

import link.agroculturescare.error.UIError
import link.agroculturescare.error.toLoadUIError

internal fun GreenhouseViewState.withLoadFailure(failure: Throwable, mapper: GreenhouseUiMapper): GreenhouseViewState {
    val error = mapper.mapError(failure)
    return when (failure.toLoadUIError(hasContent = data != null)) {
        is UIError.Blocking -> copy(isLoading = false, blockingError = error, uiError = null)
        is UIError.Warning -> copy(isLoading = false, uiError = error, blockingError = null)
    }
}
