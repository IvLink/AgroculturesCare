package link.agroculturescare.rag.di

import kotlinx.coroutines.Dispatchers
import link.agroculturescare.embeddings.MiniLmEmbedder
import link.agroculturescare.rag.domain.repository.RagRepository
import link.agroculturescare.rag.domain.usecase.IndexKnowledgeUseCase
import link.agroculturescare.rag.domain.usecase.SearchKnowledgeUseCase
import link.agroculturescare.vectorstore.VectorStore
import org.koin.core.module.Module
import org.koin.core.module.dsl.factoryOf
import org.koin.dsl.module

/**
 * MiniLmEmbedder/VectorStore держат нативные ресурсы (ONNX-сессию, ObjectBox BoxStore) —
 * single, а не factory, чтобы не пересоздавать их на каждую инъекцию (см. logic-koin-feature-wiring:
 * factoryOf — дефолт для дешёвых/stateless биндингов, для тяжёлых ресурсов нужен single).
 * RagRepository — единственная реализация, без интерфейса, поэтому регистрируется напрямую.
 */
internal val ragDataModule: Module.() -> Unit = {
    single { MiniLmEmbedder.fromAssets(get()) }
    single { VectorStore(get()) }
    factoryOf(::RagRepository)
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
}

val ragModule = module {
    ragDataModule()
    ragDomainModule()
}
