package link.agroculturescare.rag

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.test.assertSame
import kotlin.test.assertTrue
import link.agroculturescare.core.di.coreModule
import link.agroculturescare.rag.di.ragModule
import link.agroculturescare.rag.domain.KnowledgePreparationCoordinator
import link.agroculturescare.rag.domain.repository.KnowledgeSource
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/** Проверяет RAG-модуль и его asset без загрузки ONNX/Gemma на эмуляторе. */
@RunWith(AndroidJUnit4::class)
class RagModuleDeviceTest {
    @Test
    fun loadsBundledMarkdownFromItsOwnModuleAndSharesPreparationCoordinator() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val graph = koinApplication {
            modules(coreModule, ragModule, module { single<Context> { context } })
        }.koin

        val markdown = graph.get<KnowledgeSource>().readMarkdown()
        assertTrue(markdown.contains("Phytophthora infestans"))
        assertTrue(markdown.contains("## Фитофтороз"))
        assertSame(graph.get<KnowledgePreparationCoordinator>(), graph.get<KnowledgePreparationCoordinator>())
    }
}
