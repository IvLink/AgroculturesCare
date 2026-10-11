package link.agroculturescare.history.flow

import link.agroculturescare.error.UIError
import link.agroculturescare.error.toLoadUIError

internal fun HistoryViewState.withLoadFailure(failure: Throwable): HistoryViewState = when (failure.toLoadUIError(hasContent = hasLoaded)) {
    is UIError.Blocking -> copy(isLoading = false, blockingError = HistoryUIError.LOAD_FAILED, uiError = null)
    is UIError.Warning -> copy(isLoading = false, uiError = HistoryUIError.LOAD_FAILED, blockingError = null)
}
