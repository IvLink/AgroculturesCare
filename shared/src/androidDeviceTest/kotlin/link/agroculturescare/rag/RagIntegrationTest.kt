package link.agroculturescare.rag

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import link.agroculturescare.LLM_BACKEND
import link.agroculturescare.core.di.coreModule
import link.agroculturescare.document.PdfReader
import link.agroculturescare.embeddings.MultilingualE5Embedder
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.llm.llmBackendOf
import link.agroculturescare.RERANK_MODE
import link.agroculturescare.rag.di.ragRepositoryModule
import link.agroculturescare.rag.rerank.RerankMode
import link.agroculturescare.rag.di.ragDomainModule
import link.agroculturescare.rag.domain.repository.RagRepository
import link.agroculturescare.rag.domain.usecase.AskKnowledgeUseCase
import link.agroculturescare.rag.domain.usecase.IndexDocumentUseCase
import link.agroculturescare.rag.domain.usecase.IndexKnowledgeUseCase
import link.agroculturescare.rag.domain.usecase.SearchKnowledgeUseCase
import link.agroculturescare.rag.model.AskKnowledgeParams
import link.agroculturescare.rag.model.IndexDocumentParams
import link.agroculturescare.rag.model.IndexKnowledgeParams
import link.agroculturescare.rag.model.SearchKnowledgeParams
import link.agroculturescare.vectorstore.VectorStore
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.dsl.koinApplication
import org.koin.dsl.module

@RunWith(AndroidJUnit4::class)
class RagIntegrationTest {

    @Test
    fun indexesAndRetrievesRealTextThroughDiGraph() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val testDataModule = module {
            single<Context> { context }
            single { MultilingualE5Embedder.fromFiles(get()) }
            single { VectorStore(get(), dbName = "rag_integration_test_${System.currentTimeMillis()}") }
            single { GemmaEngine.fromFile(get(), llmBackendOf(LLM_BACKEND)) }
            single { PdfReader(get()) }
            // Тот же режим reranker'а, что у приложения (см. generateTestSecrets).
            single { RerankMode.valueOf(RERANK_MODE) }
            ragRepositoryModule()
        }
        val koin = koinApplication {
            modules(coreModule, testDataModule, module { ragDomainModule() })
        }.koin

        val indexKnowledge = koin.get<IndexKnowledgeUseCase>()
        val searchKnowledge = koin.get<SearchKnowledgeUseCase>()

        indexKnowledge.execute(
            IndexKnowledgeParams(text = "Yellow spots on tomato leaves indicate early blight")
        ).getOrThrow()
        indexKnowledge.execute(
            IndexKnowledgeParams(text = "Overwatering causes root rot in most houseplants")
        ).getOrThrow()

        val results = searchKnowledge.execute(
            SearchKnowledgeParams(query = "leaves have yellow spots", maxResults = 1)
        ).getOrThrow()

        assertTrue(results.isNotEmpty(), "Ожидали хотя бы один результат поиска")
        assertTrue(
            results.first().text.contains("blight"),
            "Ожидали, что ближайшим по смыслу окажется текст про blight, получили: ${results.first().text}"
        )

        koin.get<VectorStore>().close()
        koin.get<GemmaEngine>().close()
    }

    @Test
    fun answersQuestionUsingRetrievedContextThroughDiGraph() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val testDataModule = module {
            single<Context> { context }
            single { MultilingualE5Embedder.fromFiles(get()) }
            single { VectorStore(get(), dbName = "rag_integration_test_${System.currentTimeMillis()}") }
            single { GemmaEngine.fromFile(get(), llmBackendOf(LLM_BACKEND)) }
            single { PdfReader(get()) }
            // Тот же режим reranker'а, что у приложения (см. generateTestSecrets).
            single { RerankMode.valueOf(RERANK_MODE) }
            ragRepositoryModule()
        }
        val koin = koinApplication {
            modules(coreModule, testDataModule, module { ragDomainModule() })
        }.koin

        val indexKnowledge = koin.get<IndexKnowledgeUseCase>()
        val askKnowledge = koin.get<AskKnowledgeUseCase>()

        indexKnowledge.execute(
            IndexKnowledgeParams(text = "The recommended watering interval for basil is every two days")
        ).getOrThrow()

        val answer = askKnowledge.execute(
            AskKnowledgeParams(query = "How often should I water basil?", maxResults = 1)
        ).getOrThrow().text

        /*
         * "два" наравне с "two"/"2": промпт ответа портирован из MiniRag и написан по-русски
         * (см. RagRepository.buildPrompt), поэтому на англоязычный фикстурный вопрос модель тоже
         * отвечает по-русски. Проверяем то же, что и раньше — что в ответ дошёл именно факт из
         * найденного контекста (интервал в два дня), а не язык ответа.
         */
        /*
         * Цифра проверяется как ОТДЕЛЬНОЕ число, а не подстрокой: `contains("2")` срабатывал на
         * любом числе с двойкой («каждые 12 дней», «2024»), то есть проходил и на ответе с чужим
         * интервалом.
         */
        assertTrue(
            answer.contains("two", ignoreCase = true) || answer.contains("два", ignoreCase = true) ||
                Regex("""(?<!\d)2(?!\d)""").containsMatchIn(answer),
            "Ожидали, что ответ использует найденный контекст (интервал полива — два дня), получили: $answer"
        )

        koin.get<VectorStore>().close()
        koin.get<GemmaEngine>().close()
    }

    /**
     * multilingual-e5-small (см. MultilingualE5Embedder) заменил all-MiniLM-L6-v2 именно из-за
     * этого сценария: у MiniLM в словаре токенизатора не было ни одного кириллического токена,
     * и топ-5 по этому же запросу возвращал не тот раздел документа (см. историю — диагностика
     * с реальным PDF). Здесь проверяем не только механику пайплайна, но и то, что retrieval
     * реально поднимает нужный раздел на русском языке.
     */
    @Test
    fun indexesAndAnswersFromRealPdfThroughDiGraph() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val testDataModule = module {
            single<Context> { context }
            single { MultilingualE5Embedder.fromFiles(get()) }
            single { VectorStore(get(), dbName = "rag_integration_test_${System.currentTimeMillis()}") }
            single { GemmaEngine.fromFile(get(), llmBackendOf(LLM_BACKEND)) }
            single { PdfReader(get()) }
            // Тот же режим reranker'а, что у приложения (см. generateTestSecrets).
            single { RerankMode.valueOf(RERANK_MODE) }
            ragRepositoryModule()
        }
        val koin = koinApplication {
            modules(coreModule, testDataModule, module { ragDomainModule() })
        }.koin

        val pdfFile = File(context.cacheDir, "bolezni-tomat.pdf")
        instrumentation.context.assets.open("bolezni-tomat.pdf").use { input ->
            pdfFile.outputStream().use { output -> input.copyTo(output) }
        }

        val indexDocument = koin.get<IndexDocumentUseCase>()
        val searchKnowledge = koin.get<SearchKnowledgeUseCase>()
        val askKnowledge = koin.get<AskKnowledgeUseCase>()

        indexDocument.execute(IndexDocumentParams(filePath = pdfFile.absolutePath)).getOrThrow()

        val searchResults = searchKnowledge.execute(
            SearchKnowledgeParams(query = "Какой возбудитель фитофтороза томата?", maxResults = 3)
        ).getOrThrow()
        assertTrue(
            searchResults.any { it.text.contains("итофтороз", ignoreCase = true) },
            "Ожидали, что поиск поднимет раздел про фитофтороз, получили: " +
                searchResults.joinToString("\n---\n") { it.text.take(200) }
        )

        val answer = askKnowledge.execute(
            AskKnowledgeParams(query = "Какой возбудитель фитофтороза томата?", maxResults = 3)
        ).getOrThrow().text
        /*
         * Название возбудителя, а не болезни. Слово «фитофтор» стоит в самом вопросе, поэтому оно
         * есть и в отказе «в контексте нет данных о фитофторозе» — на таком ответе проверка
         * проходила, хотя контекст до модели не доехал. `Phytophthora infestans` в вопросе нет:
         * оно может прийти только из найденного фрагмента PDF.
         */
        assertTrue(
            answer.contains("Phytophthora", ignoreCase = true) ||
                answer.contains("infestans", ignoreCase = true) ||
                answer.contains("инфестанс", ignoreCase = true),
            "Ожидали, что ответ будет опираться на найденный в PDF раздел про фитофтороз, получили: $answer"
        )

        koin.get<VectorStore>().close()
        koin.get<GemmaEngine>().close()
    }
}
