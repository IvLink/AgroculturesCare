package link.agroculturescare.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import link.agroculturescare.agent.di.agentModule
import link.agroculturescare.agent.domain.usecase.AskAgentUseCase
import link.agroculturescare.agent.model.AgentUseCases
import link.agroculturescare.rag.domain.usecase.PrepareKnowledgeUseCase
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module

internal class AgentUseCasesWiringTest {
    @Test
    fun whenAgentAggregateIsCreatedThenEachHeavyDependencyWaitsForItsOwnStep() {
        val constructed = mutableListOf<String>()
        val application = startKoin {
            modules(
                agentModule,
                module {
                    factory<PrepareKnowledgeUseCase> {
                        constructed += "prepare"
                        error("E5 не должен загружаться при создании AgentUseCases")
                    }
                    factory<AskAgentUseCase> {
                        constructed += "ask"
                        error("Gemma не должна загружаться при создании AgentUseCases")
                    }
                }
            )
        }
        try {
            val useCases = application.koin.get<AgentUseCases>()
            assertEquals(emptyList(), constructed)

            assertFails { useCases.ask }
            assertEquals(listOf("ask"), constructed, "Запрос не должен поднимать prepare")

            assertFails { useCases.prepare }
            assertEquals(listOf("ask", "prepare"), constructed)
        } finally {
            stopKoin()
        }
    }
}
