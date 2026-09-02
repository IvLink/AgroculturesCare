package link.agroculturescare.rag

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import link.agroculturescare.core.di.coreModule
import link.agroculturescare.document.PdfReader
import link.agroculturescare.embeddings.MiniLmEmbedder
import link.agroculturescare.llm.GemmaEngine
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
import org.koin.core.module.dsl.factoryOf
import org.koin.dsl.koinApplication
import org.koin.dsl.module

@RunWith(AndroidJUnit4::class)
class RagIntegrationTest {

    @Test
    fun indexesAndRetrievesRealTextThroughDiGraph() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val testDataModule = module {
            single<Context> { context }
            single { MiniLmEmbedder.fromAssets(get()) }
            single { VectorStore(get(), dbName = "rag_integration_test_${System.currentTimeMillis()}") }
            single { GemmaEngine.fromFile(get()) }
            single { PdfReader(get()) }
            factoryOf(::RagRepository)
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
            single { MiniLmEmbedder.fromAssets(get()) }
            single { VectorStore(get(), dbName = "rag_integration_test_${System.currentTimeMillis()}") }
            single { GemmaEngine.fromFile(get()) }
            single { PdfReader(get()) }
            factoryOf(::RagRepository)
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
        ).getOrThrow()

        assertTrue(
            answer.contains("two", ignoreCase = true) || answer.contains("2"),
            "Ожидали, что ответ использует найденный контекст (интервал полива — два дня), получили: $answer"
        )

        koin.get<VectorStore>().close()
        koin.get<GemmaEngine>().close()
    }

    /**
     * Проверяет только механику: PDF реально режется на чанки, чанки реально попадают
     * в векторную БД, а поиск + LLM реально отрабатывают на них без ошибок.
     *
     * Не проверяет, что ответ называет правильную болезнь — эмбеддер (all-MiniLM-L6-v2)
     * англоязычный, в словаре его токенизатора нет ни одного кириллического токена, поэтому
     * русский текст токенизируется в [UNK] и семантический поиск по русским документам
     * сейчас не различает разделы по смыслу (см. диагностику: топ-5 по запросу
     * "возбудитель фитофтороза" не включает раздел "Фитофтороз"). Это ограничение модели
     * эмбеддингов, а не чанкера/пайплайна индексации — фиксировать смысловую точность
     * ответа для русских документов можно будет только после замены на мультиязычную
     * embedding-модель.
     */
    @Test
    fun indexesAndAnswersFromRealPdfThroughDiGraph() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val testDataModule = module {
            single<Context> { context }
            single { MiniLmEmbedder.fromAssets(get()) }
            single { VectorStore(get(), dbName = "rag_integration_test_${System.currentTimeMillis()}") }
            single { GemmaEngine.fromFile(get()) }
            single { PdfReader(get()) }
            factoryOf(::RagRepository)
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
        assertTrue(searchResults.isNotEmpty(), "Ожидали, что чанки реального PDF попали в векторную БД")

        val answer = askKnowledge.execute(
            AskKnowledgeParams(query = "Какой возбудитель фитофтороза томата?", maxResults = 3)
        ).getOrThrow()
        assertTrue(answer.isNotBlank(), "Ожидали непустой ответ модели по контексту из реального PDF")

        koin.get<VectorStore>().close()
        koin.get<GemmaEngine>().close()
    }
}
