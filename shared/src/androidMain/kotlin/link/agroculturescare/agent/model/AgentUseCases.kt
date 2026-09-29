package link.agroculturescare.agent.model

import link.agroculturescare.core.usecase.UseCase

/** Шаги свободного вопроса; получение use case не должно загружать Gemma/E5 на Main. */
interface AgentUseCases {
    val prepare: UseCase<Unit, Boolean>
    val ask: UseCase<AskAgentParams, String>
}
