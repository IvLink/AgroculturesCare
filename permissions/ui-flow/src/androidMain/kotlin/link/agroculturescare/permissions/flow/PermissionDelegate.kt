package link.agroculturescare.permissions.flow

import androidx.compose.runtime.State
import link.agroculturescare.permissions.model.PermissionResult

interface PermissionDelegate {
    val result: PermissionResult
    fun onRequest()
}

internal fun PermissionDelegate(state: State<PermissionResult>, request: () -> Unit) = object : PermissionDelegate {
    override val result get() = state.value
    override fun onRequest() = request()
}
