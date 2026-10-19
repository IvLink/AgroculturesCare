package link.agroculturescare.greenhouse.model

/** Rule identities shared by the demo and server episodes; real thresholds require calibration. */
enum class GreenhouseEvent {
    OVERHEAT,
    COLD_SOIL,
    DRY_SOIL,
    USB_DISCONNECTED,
}
