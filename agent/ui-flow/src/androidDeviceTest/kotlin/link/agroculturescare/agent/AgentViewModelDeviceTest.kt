package link.agroculturescare.agent

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import link.agroculturescare.AgentProgressReader
import link.agroculturescare.AgentUIEvent
import link.agroculturescare.AgentUiState
import link.agroculturescare.agent.flow.AgentViewModel
import link.agroculturescare.agent.flow.di.agentUiFlowModule
import link.agroculturescare.agent.model.AgentRunProgress
import link.agroculturescare.agent.model.AgentUseCases
import link.agroculturescare.agent.model.AskAgentParams
import link.agroculturescare.core.usecase.UseCase
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/** Без файлов моделей: проверяет сам flow и поток, на котором разрешаются ленивые свойства. */
@RunWith(AndroidJUnit4::class)
class AgentViewModelDeviceTest {
    @Test
    fun preparesAndAnswersWithoutResolvingHeavyPropertiesOnMain() = runBlocking {
        val questions = mutableListOf<String>()
        val useCases = object : AgentUseCases {
            override val prepare: UseCase<Unit, Boolean>
                get() {
                    check(Looper.myLooper() != Looper.getMainLooper()) { "E5 разрешён на Main" }
                    return object : UseCase<Unit, Boolean> {
                        override suspend fun execute(param: Unit): Result<Boolean> = Result.success(true)
                    }
                }

            override val ask: UseCase<AskAgentParams, String>
                get() {
                    check(Looper.myLooper() != Looper.getMainLooper()) { "Gemma разрешена на Main" }
                    return object : UseCase<AskAgentParams, String> {
                        override suspend fun execute(param: AskAgentParams): Result<String> {
                            questions += param.query
                            return Result.success("Ответ для: ${param.query}")
                        }
                    }
                }
        }
        val progress = object : AgentProgressReader {
            override val state: StateFlow<AgentRunProgress> = MutableStateFlow(AgentRunProgress())
        }
        val application = koinApplication {
            modules(agentUiFlowModule, module {
                single<AgentUseCases> { useCases }
                single<AgentProgressReader> { progress }
            })
        }
        val viewModel = application.koin.get<AgentViewModel>()

        withTimeout(5_000) { viewModel.state.first { it is AgentUiState.Idle } }
        viewModel.onUIEvent(AgentUIEvent.OnAsk("Что с томатом?"))
        val answer = withTimeout(5_000) {
            viewModel.state.first { it is AgentUiState.Answer }
        } as AgentUiState.Answer

        assertEquals(listOf("Что с томатом?"), questions)
        assertEquals("Что с томатом?", answer.question)
        assertEquals("Ответ для: Что с томатом?", answer.text)
        assertEquals(emptyList(), answer.sources)
        application.close()
    }
}
