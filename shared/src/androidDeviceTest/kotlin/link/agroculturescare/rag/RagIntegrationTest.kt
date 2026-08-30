package link.agroculturescare.rag

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import link.agroculturescare.core.di.coreModule
import link.agroculturescare.embeddings.MiniLmEmbedder
import link.agroculturescare.rag.di.ragDomainModule
import link.agroculturescare.rag.domain.repository.RagRepository
import link.agroculturescare.rag.domain.usecase.IndexKnowledgeUseCase
import link.agroculturescare.rag.domain.usecase.SearchKnowledgeUseCase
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
    }
}
