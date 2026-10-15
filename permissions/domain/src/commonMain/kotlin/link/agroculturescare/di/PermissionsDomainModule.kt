package link.agroculturescare.di

import link.agroculturescare.domain.PermissionUseCasesImpl
import link.agroculturescare.domain.exception.PermissionExceptionsResolver
import link.agroculturescare.domain.usecase.CheckPermissionUseCase
import link.agroculturescare.domain.usecase.RequestCameraPermissionUseCase
import link.agroculturescare.domain.usecase.RequestLocationPermissionUseCase
import link.agroculturescare.domain.usecase.RequestNotificationsPermissionUseCase
import link.agroculturescare.permissions.model.PermissionProvider
import link.agroculturescare.permissions.model.PermissionUseCases
import org.koin.dsl.module
import kotlin.coroutines.EmptyCoroutineContext

val permissionsDomainModule = module {
    factory { (provider: PermissionProvider) -> RequestCameraPermissionUseCase(provider, EmptyCoroutineContext, PermissionExceptionsResolver()) }
    factory { (provider: PermissionProvider) -> RequestLocationPermissionUseCase(provider, EmptyCoroutineContext, PermissionExceptionsResolver()) }
    factory { (provider: PermissionProvider) -> RequestNotificationsPermissionUseCase(provider, EmptyCoroutineContext, PermissionExceptionsResolver()) }
    factory { (provider: PermissionProvider) -> CheckPermissionUseCase(provider, EmptyCoroutineContext, PermissionExceptionsResolver()) }
    factory<PermissionUseCases> { (provider: PermissionProvider) -> PermissionUseCasesImpl(provider, getKoin()) }
}
