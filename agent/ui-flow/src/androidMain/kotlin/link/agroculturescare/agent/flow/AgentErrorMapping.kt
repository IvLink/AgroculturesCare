package link.agroculturescare.agent.flow

import link.agroculturescare.AgentUiState
import link.agroculturescare.error.UIError
import link.agroculturescare.error.asBlockingUIError
import link.agroculturescare.error.toUIError

internal fun Throwable.asAgentPreparationFailure() = AgentUiState.Failure(asBlockingUIError())

internal fun Throwable.asAgentFailure(question: String): AgentUiState = when (val error = toUIError()) {
    is UIError.Blocking -> AgentUiState.Failure(error, question)
    is UIError.Warning -> AgentUiState.Question(question, error)
}
