package link.agroculturescare.domain.usecase

import kotlin.coroutines.CoroutineContext
import link.agroculturescare.data.repository.AgroAgentRepositoryImpl
import link.agroculturescare.agent.model.AskAgentParams
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase

class AskAgentUseCase(
    private val repository: AgroAgentRepositoryImpl,
    context: CoroutineContext,
    resolver: ExceptionsResolver
) : BaseUseCase<AskAgentParams, String>(context, resolver) {

    override suspend fun executeActual(param: AskAgentParams) = repository.ask(param.query)
}
