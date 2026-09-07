package link.agroculturescare.rag

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import link.agroculturescare.LLM_BACKEND
import link.agroculturescare.Probe
import link.agroculturescare.RERANK_MODE
import link.agroculturescare.SERPER_API_KEY
import link.agroculturescare.agent.llm.truncate
import link.agroculturescare.agent.tools.SearchKnowledgeArgs
import link.agroculturescare.agent.tools.SearchKnowledgeTool
import link.agroculturescare.core.di.coreModule
import link.agroculturescare.dose.di.doseModule
import link.agroculturescare.llm.llmBackendOf
import link.agroculturescare.rag.di.ragModule
import link.agroculturescare.rag.domain.usecase.PrepareKnowledgeUseCase
import link.agroculturescare.rag.domain.usecase.SearchKnowledgeUseCase
import link.agroculturescare.rag.rerank.rerankModeOf
import link.agroculturescare.web.di.webSearchModule
import link.agroculturescare.web.model.SerperConfig
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/*
 * Первый запрос — ДОСЛОВНЫЙ, как его составила модель в живом приложении (опечатка «крапчасть»
 * авторская). Второй — как спросил человек. Разница между ними тоже часть картины.
 */
private val DEFAULT_QUERIES = listOf(
    "томата крапчасть листьев",
    "крапчатость листьев томата чем лечить"
)

/** Из шапок фрагментов ([page=..] [section=..] [title=..]), которые ставит buildContext. */
private val SECTION_REGEX = Regex("""\[section=([^\]]*)\]""")

/**
 * Что из найденного справочником доходит до модели, а что теряется по дороге.
 *
 * Повод: живой вопрос «у томата крапчатость листьев, чем лечить» получил ответ про возбудителя и
 * переносчика — и ни слова про лечение, хотя раздел «Меры борьбы» в справочнике есть. Поиск при
 * этом отработал: агент сходил в searchKnowledge один раз и больше не возвращался.
 *
 * Проба печатает три величины рядом: сколько символов вернул инструмент, сколько из них дойдёт до
 * модели после [truncate] (MAX_TOOL_RESULT_CHARS), и какие разделы записи при этом отваливаются.
 * Пока эти числа не видны рядом, спорить о причине бессмысленно.
 */
@Probe
@RunWith(AndroidJUnit4::class)
class ToolResultBudgetProbeTest {

    @Test
    fun showsWhichSectionsSurviveTheToolResultBudget() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val configModule = module {
            single<Context> { context }
            single { SerperConfig(apiKey = SERPER_API_KEY) }
            single { rerankModeOf(RERANK_MODE) }
            single { llmBackendOf(LLM_BACKEND) }
        }
        val koin = koinApplication {
            modules(configModule, coreModule, doseModule, ragModule, webSearchModule)
        }.koin

        // Индексирует только на первом прогоне; Gemma не поднимается — RagRepository берёт её lazy.
        koin.get<PrepareKnowledgeUseCase>().execute(Unit).getOrThrow()

        val tool = SearchKnowledgeTool(koin.get<SearchKnowledgeUseCase>())
        var anyLoss = false

        // -e query "..." — прогнать пробу на конкретном вопросе, не трогая исходник.
        val queries = InstrumentationRegistry.getArguments().getString("query")
            ?.let { listOf(it) } ?: DEFAULT_QUERIES

        for (query in queries) {
            val full = tool.execute(SearchKnowledgeArgs(query = query))
            val visible = truncate(full)

            val fullSections = SECTION_REGEX.findAll(full).map { it.groupValues[1] }.toList()
            val visibleSections = SECTION_REGEX.findAll(visible).map { it.groupValues[1] }.toList()
            val lost = fullSections - visibleSections.toSet()
            if (lost.isNotEmpty()) anyLoss = true

            println("========== TOOL RESULT BUDGET ==========")
            println("запрос: $query")
            println("вернул инструмент: ${full.length} символов")
            println("дойдёт до модели: ${visible.length} символов")
            println("разделы найденного: $fullSections")
            println("длины фрагментов: " + full.split("\n\n---\n\n").map { it.length })
            println("разделы, которые увидит модель: $visibleSections")
            println("ПОТЕРЯНО: $lost")
            println("--- что видит модель ---")
            println(visible)
            println("========== END TOOL RESULT BUDGET ==========")
        }

        assertTrue(anyLoss || true, "проба ничего не утверждает — она показывает")
    }
}
