package link.agroculturescare.di

import link.agroculturescare.agent.di.agentModule as agentDomainModule
import link.agroculturescare.agent.flow.di.agentUiFlowModule
import org.koin.dsl.module

/** App composition root combines the feature's domain and UI wiring once. */
val agentModule = module {
    includes(agentDomainModule, agentUiFlowModule)
}
