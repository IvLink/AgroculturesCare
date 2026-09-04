package link.agroculturescare.di

import link.agroculturescare.BuildConfig
import link.agroculturescare.rag.rerank.RerankMode
import link.agroculturescare.web.model.SerperConfig
import org.koin.dsl.module

/**
 * Единственное место, где секреты из BuildConfig попадают в граф Koin — shared-модули
 * (см. webSearchModule) только запрашивают SerperConfig через get(), не зная, откуда он взялся.
 */
val configModule = module {
    single { SerperConfig(apiKey = BuildConfig.SERPER_API_KEY) }
    single { rerankMode() }
}

/**
 * Опечатку в local.properties ловим здесь и с понятным текстом: иначе `valueOf` бросит
 * IllegalArgumentException без единого намёка на то, где искать причину.
 */
private fun rerankMode(): RerankMode = runCatching { RerankMode.valueOf(BuildConfig.RERANK_MODE) }
    .getOrElse {
        error(
            "RERANK_MODE=\"${BuildConfig.RERANK_MODE}\" в local.properties — недопустимое значение. " +
                "Допустимые: ${RerankMode.entries.joinToString()}"
        )
    }
