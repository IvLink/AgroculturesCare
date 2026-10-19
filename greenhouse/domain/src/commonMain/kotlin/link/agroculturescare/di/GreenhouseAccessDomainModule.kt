package link.agroculturescare.di

import kotlinx.coroutines.Dispatchers
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.data.repository.*
import link.agroculturescare.domain.*
import link.agroculturescare.domain.usecase.*
import link.agroculturescare.greenhouse.model.SiteAccessUseCases
import org.koin.core.module.dsl.factoryOf
import org.koin.dsl.*

val greenhouseAccessDomainModule = module {
    factoryOf(::SiteAccessRepository)
    factoryOf(::SiteAccessLocalRepository)
    factory<SiteAccessCredentialProvider> { SiteAccessCredentialProviderImpl(get()) }
    factory { GetSiteAccessStatusUseCase(get(), Dispatchers.Default, DefaultExceptionsResolver()) }
    factory { PairSiteAccessUseCase(get(), get(), get(), Dispatchers.Default, DefaultExceptionsResolver()) }
    factoryOf(::SiteAccessUseCasesImpl) bind SiteAccessUseCases::class
}
