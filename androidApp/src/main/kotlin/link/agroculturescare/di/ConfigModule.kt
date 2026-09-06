package link.agroculturescare.di

import link.agroculturescare.BuildConfig
import link.agroculturescare.llm.llmBackendOf
import link.agroculturescare.rag.rerank.rerankModeOf
import link.agroculturescare.web.model.SerperConfig
import org.koin.dsl.module

/**
 * Единственное место, где секреты из BuildConfig попадают в граф Koin — shared-модули
 * (см. webSearchModule) только запрашивают SerperConfig через get(), не зная, откуда он взялся.
 */
val configModule = module {
    single { SerperConfig(apiKey = BuildConfig.SERPER_API_KEY) }
    // Разбор и текст ошибки живут рядом с самим RerankMode — там их покрывает RerankModeParsingTest.
    single { rerankModeOf(BuildConfig.RERANK_MODE) }
    // То же самое для бэкенда Gemma: разбор и текст ошибки живут рядом с LlmBackend.
    single { llmBackendOf(BuildConfig.LLM_BACKEND) }
}
