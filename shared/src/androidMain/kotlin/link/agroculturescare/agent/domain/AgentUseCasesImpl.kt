package link.agroculturescare.agent.domain

import link.agroculturescare.agent.domain.usecase.AskAgentUseCase
import link.agroculturescare.agent.model.AgentUseCases
import link.agroculturescare.agent.model.AskAgentParams
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.rag.domain.usecase.PrepareKnowledgeUseCase
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/** Koin-разрешение на границе flow; свойства создаются только при вызове соответствующего шага. */
class AgentUseCasesImpl : AgentUseCases, KoinComponent {
    override val prepare: UseCase<Unit, Boolean> by inject<PrepareKnowledgeUseCase>()
    override val ask: UseCase<AskAgentParams, String> by inject<AskAgentUseCase>()
}
