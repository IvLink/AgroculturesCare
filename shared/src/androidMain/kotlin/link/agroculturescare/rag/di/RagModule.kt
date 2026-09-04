package link.agroculturescare.rag.di

import kotlinx.coroutines.Dispatchers
import link.agroculturescare.document.PdfReader
import link.agroculturescare.embeddings.MultilingualE5Embedder
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.rag.domain.repository.RagRepository
import link.agroculturescare.rag.rerank.BgeReranker
import link.agroculturescare.rag.domain.usecase.AskKnowledgeUseCase
import link.agroculturescare.rag.domain.usecase.IndexDocumentUseCase
import link.agroculturescare.rag.domain.usecase.IndexKnowledgeUseCase
import link.agroculturescare.rag.domain.usecase.SearchKnowledgeUseCase
import link.agroculturescare.vectorstore.VectorStore
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * MultilingualE5Embedder/VectorStore/GemmaEngine/PdfReader/BgeReranker держат нативные ресурсы (ONNX-сессия,
 * ObjectBox BoxStore, LiteRT-LM Engine+Conversation, PDFBox resource loader) — single, а не factory,
 * чтобы не пересоздавать их на каждую инъекцию (см. logic-koin-feature-wiring: factoryOf — дефолт
 * для дешёвых/stateless биндингов, для тяжёлых ресурсов нужен single).
 * RagRepository — единственная реализация, без интерфейса, поэтому регистрируется напрямую.
 */
internal val ragDataModule: Module.() -> Unit = {
    single { MultilingualE5Embedder.fromAssets(get()) }
    single { VectorStore(get()) }
    single { GemmaEngine.fromFile(get()) }
    single { PdfReader(get()) }
    single { BgeReranker.fromFiles(get()) }
    factory {
        RagRepository(
            embedder = get(),
            vectorStore = get(),
            llm = lazy { get<GemmaEngine>() },
            pdfReader = get(),
            reranker = get()
        )
    }
}

internal val ragDomainModule: Module.() -> Unit = {
    factory {
        IndexKnowledgeUseCase(
            repository = get(),
            context = Dispatchers.Default,
            resolver = get()
        )
    }
    factory {
        SearchKnowledgeUseCase(
            repository = get(),
            context = Dispatchers.Default,
            resolver = get()
        )
    }
    factory {
        AskKnowledgeUseCase(
            repository = get(),
            context = Dispatchers.Default,
            resolver = get()
        )
    }
    factory {
        IndexDocumentUseCase(
            repository = get(),
            context = Dispatchers.Default,
            resolver = get()
        )
    }
}

val ragModule = module {
    ragDataModule()
    ragDomainModule()
}
