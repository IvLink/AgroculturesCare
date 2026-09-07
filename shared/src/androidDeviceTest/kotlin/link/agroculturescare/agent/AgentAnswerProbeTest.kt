package link.agroculturescare.agent

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import link.agroculturescare.LLM_BACKEND
import link.agroculturescare.Probe
import link.agroculturescare.RERANK_MODE
import link.agroculturescare.SERPER_API_KEY
import link.agroculturescare.agent.di.agentModule
import link.agroculturescare.agent.domain.usecase.AskAgentUseCase
import link.agroculturescare.agent.model.AskAgentParams
import link.agroculturescare.core.di.coreModule
import link.agroculturescare.dose.di.doseModule
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.llm.llmBackendOf
import link.agroculturescare.rag.di.ragModule
import link.agroculturescare.rag.domain.usecase.PrepareKnowledgeUseCase
import link.agroculturescare.rag.rerank.rerankModeOf
import link.agroculturescare.vectorstore.VectorStore
import link.agroculturescare.web.di.webSearchModule
import link.agroculturescare.web.model.SerperConfig
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.dsl.koinApplication
import org.koin.dsl.module

private const val DEFAULT_QUESTION = "жёлтая курчавость листьев, чем лечить?"

/**
 * Прогоняет живой вопрос через ТОТ ЖЕ путь, что и приложение: продовый Koin-граф ->
 * [AskAgentUseCase] -> AgroAgentRepository -> агент.
 *
 * Отличие от AgentEvalTest принципиальное: тот собирает агента руками и вызывает `agent.run`
 * напрямую, минуя репозиторий. Всё, что репозиторий делает вокруг вызова — отмена и спасение уже
 * написанного ответа, — в eval-прогоне не проверяется вовсе. А ломается на практике именно это.
 *
 * adb shell "am instrument -w -e class link.agroculturescare.agent.AgentAnswerProbeTest \
 *   -e question 'ваш вопрос' link.agroculturescare.shared.test/androidx.test.runner.AndroidJUnitRunner"
 */
@Probe
@RunWith(AndroidJUnit4::class)
class AgentAnswerProbeTest {

    @Test
    fun answersOneQuestionThroughTheAppGraph() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val question = InstrumentationRegistry.getArguments().getString("question") ?: DEFAULT_QUESTION

        val configModule = module {
            single<Context> { context }
            single { SerperConfig(apiKey = SERPER_API_KEY) }
            single { rerankModeOf(RERANK_MODE) }
            single { llmBackendOf(LLM_BACKEND) }
        }
        val koin = koinApplication {
            modules(agentModule, configModule, coreModule, doseModule, ragModule, webSearchModule)
        }.koin

        koin.get<PrepareKnowledgeUseCase>().execute(Unit).getOrThrow()

        val startedAt = System.currentTimeMillis()
        val answer = koin.get<AskAgentUseCase>().execute(AskAgentParams(query = question))
            .getOrElse { failure -> "!!! ${failure::class.simpleName}: ${failure.message}" }
        val seconds = (System.currentTimeMillis() - startedAt) / 1000

        println("========== AGENT ANSWER (${seconds}s) ==========")
        println("ВОПРОС: $question")
        println("ИНСТРУМЕНТЫ: ${koin.get<AgentProgress>().state.value.usedTools}")
        println("ОТВЕТ: $answer")
        println("========== END AGENT ANSWER ==========")

        koin.get<VectorStore>().close()
        koin.get<GemmaEngine>().close()

        assertTrue(answer.isNotBlank(), "Пустой ответ — это не ответ")
    }
}
