package link.agroculturescare.scan.mapper

import link.agroculturescare.history.model.Observation
import link.agroculturescare.history.model.ObservationResult
import link.agroculturescare.scan.domain.LeafDetectionResult
import kotlin.time.Instant

internal fun LeafDetectionResult.toObservation(id: String, capturedAt: Instant, modelId: String): Observation? = when (this) {
    is LeafDetectionResult.Disease -> Observation(id, capturedAt, ObservationResult.DISEASE_CANDIDATE,
        detection.confidence, modelId, detection.classId, detection.name)
    is LeafDetectionResult.Healthy -> Observation(id, capturedAt, ObservationResult.HEALTHY, confidence, modelId)
    is LeafDetectionResult.Uncertain -> Observation(id, capturedAt, ObservationResult.UNCERTAIN, confidence, modelId)
    is LeafDetectionResult.InputRejected -> Observation(id, capturedAt, ObservationResult.INPUT_REJECTED,
        (1f - supportedProbability).coerceIn(0f, 1f), modelId)
    LeafDetectionResult.ModelUnavailable -> null
}
