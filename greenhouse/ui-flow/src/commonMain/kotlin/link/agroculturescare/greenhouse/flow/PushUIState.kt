package link.agroculturescare.greenhouse.flow

import androidx.compose.runtime.Immutable

@Immutable
data class PushUIState(val supported: Boolean, val paired: Boolean, val enabled: Boolean,
    val permissionGranted: Boolean, val syncPending: Boolean)
