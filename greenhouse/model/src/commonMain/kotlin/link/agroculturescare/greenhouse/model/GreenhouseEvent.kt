package link.agroculturescare.greenhouse.model

/** MVP demo rules; production thresholds require calibration and site configuration. */
enum class GreenhouseEvent {
    OVERHEAT,
    COLD_SOIL,
    DRY_SOIL,
}
