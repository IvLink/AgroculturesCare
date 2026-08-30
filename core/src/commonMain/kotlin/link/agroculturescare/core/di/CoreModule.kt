package link.agroculturescare.core.di

import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.core.error.ExceptionsResolver
import org.koin.core.module.dsl.factoryOf
import org.koin.dsl.bind
import org.koin.dsl.module

val coreModule = module {
    factoryOf(::DefaultExceptionsResolver) bind ExceptionsResolver::class
}
