package link.agroculturescare.history.model

import kotlin.time.Instant

/** A classifier observation, never an expert-confirmed diagnosis. Images are addressed by this ID. */
data class Observation(
    val id: String,
    val capturedAt: Instant,
    val result: ObservationResult,
    val confidence: Float?,
    val modelId: String,
    val diseaseId: String? = null,
    val diseaseName: String? = null,
)
