package link.agroculturescare.permissions.flow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import link.agroculturescare.permissions.model.*
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf
import kotlin.coroutines.coroutineContext

@Composable
fun rememberPermissionDelegate(
    kind: PermissionKind,
    automaticRequest: Boolean = true,
    onChanged: (PermissionResult) -> Unit = {},
): PermissionDelegate {
    val requester = checkNotNull(LocalPermissionRequester.current) { "PermissionHost must be installed above navigation" }
    val useCases = koinInject<PermissionUseCases>(parameters = { parametersOf(requester) })
    val callback by rememberUpdatedState(onChanged)
    val result = remember(requester, kind) { mutableStateOf(requester.check(kind)) }
    var delivered by remember(requester, kind) { mutableStateOf<PermissionResult?>(null) }
    var initialized by remember(requester, kind) { mutableStateOf(false) }
    var requestJob by remember(requester, kind) { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    fun deliver(next: PermissionResult, forced: Boolean) {
        result.value = next
        if (forced || delivered != next) {
            delivered = next
            callback(next)
        }
    }

    suspend fun resolve(automatic: Boolean) {
        try {
            val current = useCases.check.execute(kind).getOrThrow()
            val next = if (automatic && (!automaticRequest || current.status == PermissionStatus.PERMANENTLY_DENIED)) current
            else when (kind) {
                PermissionKind.CAMERA -> useCases.requestCamera.execute(Unit).getOrThrow()
                PermissionKind.LOCATION -> useCases.requestLocation.execute(Unit).getOrThrow()
                PermissionKind.NOTIFICATIONS -> useCases.requestNotifications.execute(Unit).getOrThrow()
            }
            coroutineContext.ensureActive()
            deliver(next, forced = !automatic)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            coroutineContext.ensureActive()
            deliver(PermissionResult(PermissionStatus.UNAVAILABLE), forced = !automatic)
        }
    }

    LaunchedEffect(requester, kind, useCases, automaticRequest) {
        resolve(automatic = true)
        initialized = true
    }
    LaunchedEffect(requester, kind, initialized) {
        if (initialized) requester.changes.collect { snapshot ->
            if (requestJob?.isActive != true) snapshot[kind]?.let { deliver(it, forced = false) }
        }
    }
    return PermissionDelegate(result) {
        if (initialized && requestJob?.isActive != true) requestJob = scope.launch { resolve(automatic = false) }
    }
}
