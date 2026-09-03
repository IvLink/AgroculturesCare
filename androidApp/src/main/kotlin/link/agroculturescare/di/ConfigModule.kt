package link.agroculturescare.di

import link.agroculturescare.BuildConfig
import link.agroculturescare.web.model.SerperConfig
import org.koin.dsl.module

/**
 * Единственное место, где секреты из BuildConfig попадают в граф Koin — shared-модули
 * (см. webSearchModule) только запрашивают SerperConfig через get(), не зная, откуда он взялся.
 */
val configModule = module {
    single { SerperConfig(apiKey = BuildConfig.SERPER_API_KEY) }
}
