package link.agroculturescare.permissions.model

import link.agroculturescare.core.usecase.UseCase

interface PermissionUseCases {
    val requestCamera: UseCase<Unit, PermissionResult>
    val requestLocation: UseCase<Unit, PermissionResult>
    val requestNotifications: UseCase<Unit, PermissionResult>
    val check: UseCase<PermissionKind, PermissionResult>
}
