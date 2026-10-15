package link.agroculturescare.domain

interface PushAvailabilityProvider {
    fun supported(): Boolean
    fun permissionGranted(): Boolean
}
