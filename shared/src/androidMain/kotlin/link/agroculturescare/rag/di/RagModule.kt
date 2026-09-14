package link.agroculturescare.rag.di

import kotlinx.coroutines.Dispatchers
import link.agroculturescare.document.BundledKnowledge
import link.agroculturescare.embeddings.MultilingualE5Embedder
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.llm.LlmBackend
import link.agroculturescare.rag.data.repository.RagRepositoryImpl
import link.agroculturescare.rag.domain.KnowledgePreparationCoordinator
import link.agroculturescare.rag.domain.repository.KnowledgeAnswerRepository
import link.agroculturescare.rag.domain.repository.KnowledgeIndexRepository
import link.agroculturescare.rag.domain.repository.KnowledgeSearchRepository
import link.agroculturescare.rag.domain.repository.KnowledgeSource
import link.agroculturescare.rag.rerank.BgeReranker
import link.agroculturescare.rag.rerank.RerankAvailability
import link.agroculturescare.rag.rerank.RerankMode
import link.agroculturescare.rag.domain.usecase.AskKnowledgeUseCase
import link.agroculturescare.rag.domain.usecase.IndexDocumentUseCase
import link.agroculturescare.rag.domain.usecase.IndexKnowledgeUseCase
import link.agroculturescare.rag.domain.usecase.PrepareKnowledgeUseCase
import link.agroculturescare.rag.domain.usecase.SearchKnowledgeUseCase
import link.agroculturescare.vectorstore.VectorStore
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * MultilingualE5Embedder/VectorStore/GemmaEngine/BgeReranker держат нативные ресурсы (ONNX-сессия,
 * ObjectBox BoxStore, LiteRT-LM Engine+Conversation, PDFBox resource loader) — single, а не factory,
 * чтобы не пересоздавать их на каждую инъекцию (см. logic-koin-feature-wiring: factoryOf — дефолт
 * для дешёвых/stateless биндингов, для тяжёлых ресурсов нужен single).
 * RagRepositoryImpl регистрируется один раз и привязывается к узким domain-портам ниже.
 */
internal val ragDataModule: Module.() -> Unit = {
    single { MultilingualE5Embedder.fromFiles(get()) }
    single { VectorStore(get()) }
    /*
     * Бэкенд — тем же способом, что и RerankMode ниже: кладёт его в граф приложение
     * (ConfigModule читает LLM_BACKEND из local.properties), а инструментированные тесты
     * shared собирают граф сами. Умолчание — AUTO: GPU там, где есть пригодный OpenCL,
     * иначе CPU (см. resolveLlmBackend).
     */
    single { GemmaEngine.fromFile(get(), getOrNull<LlmBackend>() ?: LlmBackend.AUTO) }
    single<KnowledgeSource> { BundledKnowledge(get()) }
    ragRepositoryModule()
}

/**
 * Сам репозиторий и его cross-encoder — отдельным блоком, потому что это же связывание нужно
 * инструментированным тестам: они переопределяют VectorStore (своя база на прогон), но собирать
 * репозиторий заново в каждом тесте значит рисковать тем, что тест проверяет не ту конфигурацию,
 * которая пойдёт в приложение.
 */
internal val ragRepositoryModule: Module.() -> Unit = {
    /*
     * getOrNull, а не get: режим кладёт в граф приложение (ConfigModule читает его из
     * local.properties), а инструментированные тесты shared собирают граф сами. Умолчание —
     * OFF, а не AUTO: cross-encoder выключен по умолчанию везде, включают его осознанно.
     */
    single { RerankAvailability(get(), getOrNull<RerankMode>() ?: RerankMode.OFF) }
    single { BgeReranker.fromFiles(get()) }
    single {
        RagRepositoryImpl(
            embedder = get(),
            vectorStore = get(),
            // lazy: поиску генерация не нужна, а движок держит 2.6 ГБ — см. RagRepositoryImpl.
            llm = lazy { get<GemmaEngine>() },
            /*
             * get<BgeReranker>() вызывается только внутри ветки: сам факт объявления синглтона
             * ничего не грузит, а на устройстве, где cross-encoder выключен, файла модели может
             * не быть вовсе — и попытка его собрать была бы исключением на ровном месте.
             */
            reranker = if (get<RerankAvailability>().isEnabled) get<BgeReranker>() else null
        )
    }
    single<KnowledgeIndexRepository> { get<RagRepositoryImpl>() }
    single<KnowledgeSearchRepository> { get<RagRepositoryImpl>() }
    single<KnowledgeAnswerRepository> { get<RagRepositoryImpl>() }
}

internal val ragDomainModule: Module.() -> Unit = {
    single { KnowledgePreparationCoordinator() }
    factory {
        PrepareKnowledgeUseCase(
            repository = get(),
            bundled = get(),
            coordinator = get(),
            context = Dispatchers.Default,
            resolver = get()
        )
    }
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
