package link.agroculturescare.greenhouse.model

data class PushStatus(val supported: Boolean, val paired: Boolean, val enabled: Boolean,
    val permissionGranted: Boolean, val syncPending: Boolean)
