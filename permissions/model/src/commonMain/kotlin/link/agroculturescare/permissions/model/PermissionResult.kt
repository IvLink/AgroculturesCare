package link.agroculturescare.permissions.model

data class PermissionResult(
    val status: PermissionStatus,
    val locationAccuracy: LocationPermissionAccuracy? = null,
) {
    val isGranted: Boolean get() = status == PermissionStatus.GRANTED
}
