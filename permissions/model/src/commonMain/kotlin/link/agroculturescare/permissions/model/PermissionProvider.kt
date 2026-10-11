package link.agroculturescare.permissions.model

import kotlinx.coroutines.flow.StateFlow

/** Platform UI adapter; no Activity, Context or Compose types cross this boundary. */
interface PermissionProvider {
    val changes: StateFlow<Map<PermissionKind, PermissionResult>>
    fun check(kind: PermissionKind): PermissionResult
    suspend fun request(kind: PermissionKind): PermissionResult
}
