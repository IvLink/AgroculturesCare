package link.agroculturescare.agent.flow

import link.agroculturescare.AgentProgressReader
import link.agroculturescare.agent.model.AgentUseCases

class AgentDependenciesContainer(
    val useCases: AgentUseCases,
    val progress: AgentProgressReader,
    val externalNavigator: AgentExternalNavigator,
)
