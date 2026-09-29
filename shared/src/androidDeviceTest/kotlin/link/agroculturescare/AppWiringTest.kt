package link.agroculturescare

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import link.agroculturescare.agent.AgentProgress
import link.agroculturescare.agent.di.agentModule
import link.agroculturescare.agent.model.AgentUseCases
import link.agroculturescare.agent.domain.usecase.AskAgentUseCase
import link.agroculturescare.agent.looksLikeUnexecutedToolCall
import link.agroculturescare.agent.model.AskAgentParams
import link.agroculturescare.agent.tools.SEARCH_KNOWLEDGE_TOOL
import link.agroculturescare.core.di.coreModule
import link.agroculturescare.diagnosis.di.diagnosisModule
import link.agroculturescare.diagnosis.model.DiagnosisUseCases
import link.agroculturescare.dose.di.doseModule
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.llm.llmBackendOf
import link.agroculturescare.rag.di.ragModule
import link.agroculturescare.rag.domain.repository.KnowledgeAnswerRepository
import link.agroculturescare.rag.domain.repository.KnowledgeIndexRepository
import link.agroculturescare.rag.domain.repository.KnowledgeSearchRepository
import link.agroculturescare.rag.domain.repository.KnowledgeSource
import link.agroculturescare.rag.domain.usecase.PrepareKnowledgeUseCase
import link.agroculturescare.rag.rerank.rerankModeOf
import link.agroculturescare.vectorstore.VectorStore
import link.agroculturescare.web.di.webSearchModule
import link.agroculturescare.web.model.SerperConfig
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/**
 * Проверяет ТОТ САМЫЙ граф, который собирает приложение, а не похожий на него.
 *
 * Все остальные инструментированные тесты собирают агента руками — и поэтому мимо них прошла
 * ошибка в самой регистрации: `AIAgent(...)` возвращает GraphAIAgent, Koin индексирует определение
 * по классу возвращаемого значения, а AgroAgentRepository просит AIAgent. Граф компилировался,
 * тесты были зелёными, а приложение упало бы на первом же вопросе. Единственная защита от такого —
 * поднять граф из продовых модулей и что-нибудь у него попросить.
 *
 * Здесь подставляется только configModule: он живёт в androidApp и читает BuildConfig, до которого
 * тестовому APK не дотянуться. Остальные модули — ровно те же, что в appComponent.
 *
 * Требует на устройстве и эмбеддер, и Gemma (см. README): тест поднимает весь хвост целиком.
 */
@RunWith(AndroidJUnit4::class)
class AppWiringTest {

    @Test
    fun indexesKnowledgeOnceAndAnswersThroughTheAppGraph() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        /*
         * Повторение configModule из androidApp — ровно то, что приложение кладёт в граф из
         * local.properties. Ключ Serper тут настоящий, но вопрос задаётся чисто справочный:
         * webSearch должен быть В ГРАФЕ (иначе проверяется не та конфигурация), но не должен
         * понадобиться для ответа.
         */
        val configModule = module {
            single<Context> { context }
            single { SerperConfig(apiKey = SERPER_API_KEY) }
            single { rerankModeOf(RERANK_MODE) }
            single { llmBackendOf(LLM_BACKEND) }
        }
        val koin = koinApplication {
            modules(agentModule, configModule, coreModule, diagnosisModule, doseModule, ragModule, webSearchModule)
        }.koin

        assertNotNull(koin.getOrNull<DiagnosisUseCases>(), "Диагноз должен получать свой агрегат из графа")
        assertNotNull(koin.getOrNull<AgentUseCases>(), "Агент должен получать свой агрегат из графа")

        /*
         * VectorStore тут продовый, с продовым именем базы, и это осознанно: подменять его на
         * временный значило бы проверять не ту конфигурацию. Прогон от прошлого прогона не зависит
         * — снятая отметка заставляет PrepareKnowledgeUseCase стереть индекс и начать заново.
         */
        koin.get<KnowledgeSource>().forgetIndexed()

        val prepare = koin.get<PrepareKnowledgeUseCase>()
        assertTrue(prepare.execute(Unit).getOrThrow(), "первый запуск обязан проиндексировать справочник")

        val indexedChunks = koin.get<VectorStore>().count()
        assertTrue(indexedChunks > 0, "после индексации база не может быть пустой")
        assertTrue(koin.get<KnowledgeIndexRepository>().hasIndex())
        assertSame<Any>(koin.get<KnowledgeIndexRepository>(), koin.get<KnowledgeSearchRepository>())
        assertSame<Any>(koin.get<KnowledgeIndexRepository>(), koin.get<KnowledgeAnswerRepository>())
        assertSame(koin.get<AgentProgress>(), koin.get<AgentProgressReader>())

        /*
         * Второй вызов — это второй запуск приложения. Индексация справочника занимает минуты, и
         * повторять её при каждом открытии нельзя.
         */
        assertFalse(prepare.execute(Unit).getOrThrow(), "повторный запуск не должен переиндексировать")
        assertEquals(indexedChunks, koin.get<VectorStore>().count(), "записи не должны задвоиться")

        val question = "Какой возбудитель фитофтороза томата?"
        val answer = koin.get<AskAgentUseCase>().execute(AskAgentParams(query = question)).getOrThrow()

        println("========== APP WIRING ==========")
        println("чанков в базе: $indexedChunks")
        println("инструменты: ${koin.get<AgentProgress>().state.value.usedTools}")
        println("ОТВЕТ: $answer")
        println("========== END APP WIRING ==========")

        assertTrue(answer.isNotBlank(), "агент вернул пустой ответ")
        assertFalse(
            looksLikeUnexecutedToolCall(answer),
            "вместо ответа вернулся невыполненный вызов инструмента: ${answer.take(200)}"
        )
        /*
         * Проверка не качества ответа, а того, что события Koog доходят до AgentProgress: на них
         * держится и «что делает агент прямо сейчас», и строка «Источники» под ответом. Молчащий
         * обработчик выглядел бы как совершенно рабочий экран — просто без единого признака жизни.
         */
        assertTrue(
            SEARCH_KNOWLEDGE_TOOL in koin.get<AgentProgress>().state.value.usedTools,
            "AgentProgress не увидел вызова searchKnowledge — события агента до экрана не доходят"
        )

        koin.get<VectorStore>().close()
        koin.get<GemmaEngine>().close()
    }
}
