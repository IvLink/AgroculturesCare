package link.agroculturescare.dose.di

import kotlinx.coroutines.Dispatchers
import link.agroculturescare.dose.domain.usecase.CalculateDoseUseCase
import org.koin.dsl.module

/**
 * CalculateDoseUseCase — чистая арифметика без I/O и без состояния, поэтому в отличие от
 * ragModule здесь нет отдельного data-модуля/репозитория — юзкейсу нечего инкапсулировать.
 */
val doseModule = module {
    factory {
        CalculateDoseUseCase(
            context = Dispatchers.Default,
            resolver = get()
        )
    }
}
