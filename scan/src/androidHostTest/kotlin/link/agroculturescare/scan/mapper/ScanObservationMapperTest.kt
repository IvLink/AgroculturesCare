package link.agroculturescare.scan.mapper

import link.agroculturescare.history.model.Observation
import link.agroculturescare.history.model.ObservationResult
import link.agroculturescare.scan.domain.DetectedDisease
import link.agroculturescare.scan.domain.LeafDetectionResult
import org.junit.Test
import kotlin.test.*
import kotlin.time.Instant

internal class ScanObservationMapperTest {
    private val id = "13572468-bdf0-4ace-8fed-0123456789ab"
    private val time = Instant.parse("2026-10-09T12:34:56.123456Z")
    private val model = "gate.onnx:sha256:gate-digest|tomato.onnx:sha256:classifier-digest"

    @Test
    fun diseasePreservesStableClassIdDisplayNameScoreCaptureIdentityTimeAndModel() {
        val result = LeafDetectionResult.Disease(DetectedDisease("Фитофтороз из справочника", 0.9375f, "late_blight"))
        assertEquals(Observation(id, time, ObservationResult.DISEASE_CANDIDATE, 0.9375f, model,
            "late_blight", "Фитофтороз из справочника"), result.toObservation(id, time, model))
    }

    @Test
    fun legacyDiseaseWithoutExplicitClassIdRetainsNameAsItsFallbackId() {
        val disease = DetectedDisease("Legacy disease label", 0.95f)
        val actual = assertNotNull(LeafDetectionResult.Disease(disease).toObservation(id, time, model))
        assertEquals("Legacy disease label", actual.diseaseId)
        assertEquals(disease.name, actual.diseaseName)
    }

    @Test
    fun healthyAndUncertainPreserveNullZeroAndRealConfidenceWithoutInventingDiseaseFields() {
        listOf(null, 0f, 0.8125f, 1f).forEach { score ->
            assertEquals(Observation(id, time, ObservationResult.HEALTHY, score, model),
                LeafDetectionResult.Healthy(score).toObservation(id, time, model))
            assertEquals(Observation(id, time, ObservationResult.UNCERTAIN, score, model),
                LeafDetectionResult.Uncertain(score).toObservation(id, time, model))
        }
    }

    @Test
    fun rejectedInputRecordsComplementOfSupportedProbabilityAndClampsItToConfidenceBounds() {
        listOf(0.25f to 0.75f, 0f to 1f, 1f to 0f, -0.25f to 1f, 1.25f to 0f).forEach { (supported, rejected) ->
            assertEquals(Observation(id, time, ObservationResult.INPUT_REJECTED, rejected, model),
                LeafDetectionResult.InputRejected(supported).toObservation(id, time, model))
        }
    }

    @Test
    fun unavailableModelNeverCreatesAnObservation() {
        assertNull(LeafDetectionResult.ModelUnavailable.toObservation(id, time, model))
    }
}
