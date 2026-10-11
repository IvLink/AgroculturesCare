package link.agroculturescare.permissions.flow

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import link.agroculturescare.permissions.model.PermissionKind
import link.agroculturescare.permissions.model.PermissionResult
import link.agroculturescare.permissions.model.PermissionStatus

/** Activity-retained request state only: never holds Context, Activity or a launcher. Main-thread confined. */
class PermissionSessionViewModel : ViewModel() {
    val changes = MutableStateFlow<Map<PermissionKind, PermissionResult>>(emptyMap())
    private var pending: Pending? = null
    private var cleared = false
    val pendingKind: PermissionKind? get() = pending?.kind

    internal fun isRequestingPermissions(kind: PermissionKind): Boolean =
        pending?.let { it.kind == kind && !it.settings } == true

    suspend fun request(kind: PermissionKind, currentStatus: () -> PermissionResult, launch: (Boolean) -> Unit): PermissionResult {
        check(!cleared) { "Permission session is cleared" }
        while (true) {
            val active = pending ?: break
            val result = active.reply.await()
            if (active.kind == kind) return result
        }
        val current = currentStatus()
        if (current.isGranted) return current
        val request = Pending(kind, current.status == PermissionStatus.PERMANENTLY_DENIED)
        pending = request
        try { launch(request.settings) }
        catch (failure: Throwable) {
            pending = null
            request.reply.completeExceptionally(failure)
            throw failure
        }
        // Cancelling one waiter must not relaunch an OS dialog after Activity recreation.
        return request.reply.await()
    }

    fun onPermissionsResult(result: PermissionResult) {
        val active = pending ?: return
        if (!active.settings) complete(active, result)
    }

    fun onHostBackground() {
        pending?.takeIf { it.settings }?.wasBackground = true
    }

    fun onHostResume(snapshot: Map<PermissionKind, PermissionResult>) {
        changes.value = snapshot
        pending?.takeIf { it.settings && it.wasBackground }?.let { active ->
            snapshot[active.kind]?.let { complete(active, it) }
        }
    }

    fun publish(snapshot: Map<PermissionKind, PermissionResult>) { changes.value = snapshot }

    private fun complete(active: Pending, result: PermissionResult) {
        if (pending !== active) return
        pending = null
        changes.value = changes.value + (active.kind to result)
        active.reply.complete(result)
    }

    override fun onCleared() {
        cleared = true
        pending?.reply?.cancel()
        pending = null
    }

    private class Pending(val kind: PermissionKind, val settings: Boolean) {
        val reply = CompletableDeferred<PermissionResult>()
        var wasBackground = false
    }
}
