package link.agroculturescare.greenhouse.flow

import link.agroculturescare.greenhouse.model.PushStatus

interface PushUiMapper {
    fun map(status: PushStatus): PushUIState
    fun mapError(failure: Throwable): PushUIError
}
