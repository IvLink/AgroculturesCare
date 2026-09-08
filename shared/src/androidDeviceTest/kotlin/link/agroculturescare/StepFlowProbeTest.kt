package link.agroculturescare

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import link.agroculturescare.dose.domain.usecase.CalculateDoseUseCase
import link.agroculturescare.dose.formatDose
import link.agroculturescare.dose.model.CalculateDoseParams
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.llm.llmBackendOf
import link.agroculturescare.query.QueryBuilder
import link.agroculturescare.rag.di.ragModule
import link.agroculturescare.rag.domain.usecase.AskKnowledgeUseCase
import link.agroculturescare.rag.domain.usecase.PrepareKnowledgeUseCase
import link.agroculturescare.rag.model.AskKnowledgeParams
import link.agroculturescare.rag.rerank.rerankModeOf
import link.agroculturescare.core.di.coreModule
import link.agroculturescare.dose.di.doseModule
import link.agroculturescare.vectorstore.VectorStore
import link.agroculturescare.web.di.webSearchModule
import link.agroculturescare.web.domain.usecase.SearchWebUseCase
import link.agroculturescare.web.model.SearchWebParams
import link.agroculturescare.web.model.SerperConfig
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.dsl.koinApplication
import org.koin.dsl.module

private const val DEFAULT_DISEASE = "вершинная гниль"

/**
 * Прогоняет все три шага основного потока на реальном устройстве и печатает, что получилось.
 *
 * Зачем отдельно от экрана: ввести кириллицу через `adb shell input text` нельзя, а болезнь в
 * справочнике называется по-русски. Кнопки проверяются тапами отдельно, здесь — содержание.
 *
 * Koog не участвует: инструмент на каждом шаге зовётся напрямую, как это делает DiagnosisViewModel.
 *
 * adb shell "am instrument -w -e class link.agroculturescare.StepFlowProbeTest \
 *   -e disease 'жёлтая курчавость листьев' \
 *   link.agroculturescare.shared.test/androidx.test.runner.AndroidJUnitRunner"
 */
@Probe
@RunWith(AndroidJUnit4::class)
class StepFlowProbeTest {

    @Test
    fun walksThroughAllThreeSteps() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val disease = InstrumentationRegistry.getArguments().getString("disease") ?: DEFAULT_DISEASE

        val configModule = module {
            single<Context> { context }
            single { SerperConfig(apiKey = SERPER_API_KEY) }
            single { rerankModeOf(RERANK_MODE) }
            single { llmBackendOf(LLM_BACKEND) }
        }
        val koin = koinApplication {
            modules(configModule, coreModule, doseModule, ragModule, webSearchModule)
        }.koin

        koin.get<PrepareKnowledgeUseCase>().execute(Unit).getOrThrow()

        println("========== STEP FLOW ==========")
        println("БОЛЕЗНЬ: $disease")

        // Шаг 1: справочник + единственный за весь сценарий вызов модели.
        val diagnosisQuery = QueryBuilder.diagnosisQuery(disease)
        var startedAt = System.currentTimeMillis()
        val answer = koin.get<AskKnowledgeUseCase>()
            .execute(AskKnowledgeParams(query = diagnosisQuery))
            .getOrThrow()
        println("--- ШАГ 1 (${(System.currentTimeMillis() - startedAt) / 1000} с)")
        println("запрос: $diagnosisQuery")
        println("разделы: ${answer.documents.mapNotNull { it.section }}")
        println(answer.text)

        // Шаг 2: товарный запрос строится из метаданных записи, модель не участвует.
        val productQuery = QueryBuilder.productQuery(disease, answer.documents)
        println("--- ШАГ 2")
        println("запрос: ${productQuery ?: "<препаратов не существует>"}")
        if (productQuery != null) {
            startedAt = System.currentTimeMillis()
            val offers = koin.get<SearchWebUseCase>()
                .execute(SearchWebParams(query = productQuery))
                .getOrThrow()
            println("предложений: ${offers.size} (${(System.currentTimeMillis() - startedAt) / 1000} с)")
            offers.forEach { offer -> println("* ${offer.title} — ${offer.snippet} — ${offer.url}") }
        }

        // Шаг 3: арифметика.
        val calculation = koin.get<CalculateDoseUseCase>().execute(
            CalculateDoseParams(areaValue = 10.0, areaUnit = "sotka", doseRatePerHa = 2.0, doseUnit = "l")
        ).getOrThrow()
        println("--- ШАГ 3")
        println(formatDose(calculation))
        println("========== END STEP FLOW ==========")

        koin.get<VectorStore>().close()
        koin.get<GemmaEngine>().close()

        assertTrue(answer.text.isNotBlank(), "Шаг 1 обязан дать ответ")
    }
}
