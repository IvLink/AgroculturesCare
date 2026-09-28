package link.agroculturescare

import android.content.Context
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.test.assertTrue
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import link.agroculturescare.dose.domain.usecase.CalculateDoseUseCase
import link.agroculturescare.dose.formatDose
import link.agroculturescare.dose.model.CalculateDoseParams
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.llm.MAX_CONTEXT_TOKENS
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
 *
 * `-e model gemma-4-E4B-it.litertlm` подменяет файл весов, не трогая приложение: план предписывает
 * пробовать E4B только после того, как MVP работает на E2B, и сравнивать их надо одним и тем же
 * прогоном, а не двумя разными пробами. Без аргумента берётся модель по умолчанию (E2B).
 */
@Probe
@RunWith(AndroidJUnit4::class)
class StepFlowProbeTest {

    /** Эталонная метка classifier → тот же запрос, что DiagnosisViewModel → локальный RAG/Gemma. */
    @Test
    fun diagnosesClassifierLateBlightLocally() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val label = "Фитофтороз (фитофторозная гниль) пасленовых"
        val configModule = module {
            single<Context> { context }
            single { rerankModeOf(RERANK_MODE) }
            single { llmBackendOf(LLM_BACKEND) }
        }
        val koin = koinApplication {
            modules(configModule, coreModule, ragModule)
        }.koin

        koin.get<PrepareKnowledgeUseCase>().execute(Unit).getOrThrow()
        val engine = koin.get<GemmaEngine>()
        try {
            val query = QueryBuilder.diagnosisQuery(label)
            val startedAt = SystemClock.elapsedRealtime()
            val answer = koin.get<AskKnowledgeUseCase>()
                .execute(AskKnowledgeParams(query = query))
                .getOrThrow()
            val elapsedMs = SystemClock.elapsedRealtime() - startedAt

            assertTrue(answer.documents.isNotEmpty(), "Справочник ничего не вернул: $query")
            assertEquals(label, answer.documents.first().title, "Первая запись должна совпадать с меткой")
            assertTrue(answer.text.isNotBlank(), "Gemma не выдала ответ")
            println("REFERENCE_RAG query=$query elapsed_ms=$elapsedMs")
            println("REFERENCE_RAG first=${answer.documents.first().title}")
            println("REFERENCE_RAG answer=${answer.text.take(1000)}")
        } finally {
            try {
                engine.close()
            } finally {
                koin.get<VectorStore>().close()
            }
        }
    }

    @Test
    fun walksThroughAllThreeSteps() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val arguments = InstrumentationRegistry.getArguments()
        val disease = arguments.getString("disease") ?: DEFAULT_DISEASE
        val model = arguments.getString("model")
        /*
         * Окно контекста замеряется, а не подбирается на глаз: KV-cache стоит ~440 КБ на токен у
         * E2B (см. MAX_CONTEXT_TOKENS), и у модели покрупнее он же решает, влезет она в телефон
         * или нет. E4B с окном 4096 на POCO F3 не влезает — lowmemorykiller убивает процесс на
         * загрузке весов.
         */
        val maxTokens = arguments.getString("maxTokens")?.toInt()

        val configModule = module {
            single<Context> { context }
            single { SerperConfig(apiKey = SERPER_API_KEY) }
            single { rerankModeOf(RERANK_MODE) }
            single { llmBackendOf(LLM_BACKEND) }
        }
        /* Объявлен ПОСЛЕ ragModule — Koin берёт последнее определение. */
        val modelModule = module {
            single {
                GemmaEngine.fromFile(
                    get(),
                    llmBackendOf(LLM_BACKEND),
                    model!!,
                    maxTokens ?: MAX_CONTEXT_TOKENS
                )
            }
        }
        val koin = koinApplication {
            modules(
                listOfNotNull(
                    configModule,
                    coreModule,
                    doseModule,
                    ragModule,
                    webSearchModule,
                    modelModule.takeIf { model != null }
                )
            )
        }.koin

        koin.get<PrepareKnowledgeUseCase>().execute(Unit).getOrThrow()

        println("========== STEP FLOW ==========")
        println("МОДЕЛЬ: ${model ?: "по умолчанию (E2B)"}, окно ${maxTokens ?: MAX_CONTEXT_TOKENS} токенов")
        println("БОЛЕЗНЬ: $disease")

        // Шаг 1: справочник + единственный за весь сценарий вызов модели.
        val diagnosisQuery = QueryBuilder.diagnosisQuery(disease)
        var startedAt = System.currentTimeMillis()
        val answer = koin.get<AskKnowledgeUseCase>()
            .execute(AskKnowledgeParams(query = diagnosisQuery))
            .getOrThrow()
        println("--- ШАГ 1 (${(System.currentTimeMillis() - startedAt) / 1000} с)")
        println("запрос: $diagnosisQuery")
        println("разделы: " + answer.documents.joinToString(" | ") { (it.title ?: "?") + " / " + (it.section ?: "—") })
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
