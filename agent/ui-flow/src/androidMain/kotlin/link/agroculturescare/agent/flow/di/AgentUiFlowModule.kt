package link.agroculturescare.agent.flow.di

import link.agroculturescare.AgentProgressReader
import link.agroculturescare.agent.flow.AgentViewModel
import link.agroculturescare.agent.flow.AgentDependenciesContainer
import link.agroculturescare.agent.flow.AgentExternalNavigator
import link.agroculturescare.agent.model.AgentUseCases
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val agentUiFlowModule = module {
    factory { (navigator: AgentExternalNavigator) -> AgentDependenciesContainer(get(), get(), navigator) }
    viewModel { parameters ->
        val container = parameters.getOrNull<AgentDependenciesContainer>()
        AgentViewModel(
            useCases = container?.useCases ?: get<AgentUseCases>(),
            progress = container?.progress ?: get<AgentProgressReader>(),
        )
    }
}
