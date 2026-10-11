package link.agroculturescare.di

import kotlinx.coroutines.Dispatchers
import kotlinx.datetime.TimeZone
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.core.error.BlockingExceptionsResolver
import link.agroculturescare.data.repository.HistoryRepository
import link.agroculturescare.domain.HistoryClockProvider
import link.agroculturescare.domain.HistoryTimeZoneProvider
import link.agroculturescare.domain.HistoryUseCasesImpl
import link.agroculturescare.domain.usecase.*
import link.agroculturescare.history.model.HistoryUseCases
import org.koin.core.module.dsl.factoryOf
import org.koin.dsl.bind
import org.koin.dsl.module
import kotlin.time.Clock

val historyDomainModule = module {
    single<HistoryClockProvider> { HistoryClockProvider { Clock.System.now() } }
    single<HistoryTimeZoneProvider> { HistoryTimeZoneProvider { TimeZone.currentSystemDefault() } }
    factoryOf(::HistoryRepository)
    factory { SaveObservationUseCase(get(), Dispatchers.Default, DefaultExceptionsResolver()) }
    factory { LoadObservationsUseCase(get(), get(), get(), Dispatchers.Default, BlockingExceptionsResolver()) }
    factory { DeleteObservationUseCase(get(), Dispatchers.Default, DefaultExceptionsResolver()) }
    factory { LoadObservationThumbnailUseCase(get(), Dispatchers.Default, DefaultExceptionsResolver()) }
    factoryOf(::HistoryUseCasesImpl) bind HistoryUseCases::class
}
