package link.agroculturescare.domain

import link.agroculturescare.domain.usecase.CheckPermissionUseCase
import link.agroculturescare.domain.usecase.RequestCameraPermissionUseCase
import link.agroculturescare.domain.usecase.RequestLocationPermissionUseCase
import link.agroculturescare.domain.usecase.RequestNotificationsPermissionUseCase
import link.agroculturescare.permissions.model.PermissionProvider
import link.agroculturescare.permissions.model.PermissionUseCases
import org.koin.core.Koin
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.parameter.parametersOf

/** Each host gets a lazy aggregate resolved against its own Koin container and requester. */
class PermissionUseCasesImpl(private val provider: PermissionProvider, private val container: Koin) : PermissionUseCases, KoinComponent {
    override fun getKoin(): Koin = container
    override val requestCamera by inject<RequestCameraPermissionUseCase> { parametersOf(provider) }
    override val requestLocation by inject<RequestLocationPermissionUseCase> { parametersOf(provider) }
    override val requestNotifications by inject<RequestNotificationsPermissionUseCase> { parametersOf(provider) }
    override val check by inject<CheckPermissionUseCase> { parametersOf(provider) }
}
