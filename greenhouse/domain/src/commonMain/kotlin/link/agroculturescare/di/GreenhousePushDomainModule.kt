package link.agroculturescare.di

import kotlinx.coroutines.Dispatchers
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.data.repository.*
import link.agroculturescare.domain.*
import link.agroculturescare.domain.usecase.*
import link.agroculturescare.greenhouse.model.GreenhousePushUseCases
import org.koin.core.module.dsl.factoryOf
import org.koin.dsl.*
import link.agroculturescare.data.local.SiteAccessLocalSource

val greenhousePushDomainModule = module {
    factoryOf(::PushRepository)
    factoryOf(::PushLocalRepository)
    single { PushOperationsProvider() }
    factory { GetPushStatusUseCase(get(), get(), Dispatchers.Default, DefaultExceptionsResolver(), getOrNull<SiteAccessLocalSource>()) }
    factory { EnablePushUseCase(get(), get(), get(), get(), get(), get(), get<GetPushStatusUseCase>(), Dispatchers.Default, DefaultExceptionsResolver(), getOrNull<SiteAccessLocalSource>()) }
    factory { DisablePushUseCase(get(), get(), get(), get(), get(), get<GetPushStatusUseCase>(), Dispatchers.Default, DefaultExceptionsResolver()) }
    factory { SyncPushUseCase(get(), get(), get(), get(), get<GetPushStatusUseCase>(), Dispatchers.Default, DefaultExceptionsResolver()) }
    factoryOf(::GreenhousePushUseCasesImpl) bind GreenhousePushUseCases::class
}
