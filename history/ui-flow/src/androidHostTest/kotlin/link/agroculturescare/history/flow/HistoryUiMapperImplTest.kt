package link.agroculturescare.history.flow

import kotlinx.datetime.TimeZone
import link.agroculturescare.history.model.Observation
import link.agroculturescare.history.model.ObservationResult
import kotlin.test.*
import kotlin.time.Instant

internal class HistoryUiMapperImplTest {
    private val mapper = HistoryUiMapperImpl(TimeZone.of("Asia/Tokyo"))
    private val candidate = Observation("13572468-bdf0-4ace-8fed-0123456789ab", Instant.parse("2026-01-02T23:05:00Z"),
        ObservationResult.DISEASE_CANDIDATE, 0.876f, "package|tomato-r9.tflite:sha256:abcdef", "late-blight", "Фитофтороз")

    @Test
    fun `when candidate is mapped then exact ID result local date disease rounded confidence and model label survive`() {
        assertEquals(listOf(HistoryObservationUiModel(candidate.id, ObservationResult.DISEASE_CANDIDATE,
            "03.01.2026 08:05", "Фитофтороз", 88, "tomato-r9.tflite")), mapper.map(listOf(candidate)))
    }

    @Test
    fun `when confidence is absent zero or one then percentages remain distinct and input order is preserved`() {
        val missing = candidate.copy(id = "missing", result = ObservationResult.INPUT_REJECTED, confidence = null, diseaseId = null, diseaseName = null, modelId = "reject-model")
        val zero = candidate.copy(id = "zero", result = ObservationResult.HEALTHY, confidence = 0f, diseaseId = null, diseaseName = null, modelId = "healthy-model")
        val one = candidate.copy(id = "one", confidence = 1f)
        assertEquals(listOf(
            HistoryObservationUiModel("missing", ObservationResult.INPUT_REJECTED, "03.01.2026 08:05", null, null, "reject-model"),
            HistoryObservationUiModel("zero", ObservationResult.HEALTHY, "03.01.2026 08:05", null, 0, "healthy-model"),
            HistoryObservationUiModel("one", ObservationResult.DISEASE_CANDIDATE, "03.01.2026 08:05", "Фитофтороз", 100, "tomato-r9.tflite"),
        ), mapper.map(listOf(missing, zero, one)))
    }

    @Test
    fun `when local time spans DST then zone rules are used rather than a fixed offset`() {
        val newYork = HistoryUiMapperImpl(TimeZone.of("America/New_York"))
        val before = candidate.copy(capturedAt = Instant.parse("2026-03-08T06:59:00Z"))
        val after = candidate.copy(capturedAt = Instant.parse("2026-03-08T07:00:00Z"))
        assertEquals(listOf("08.03.2026 01:59", "08.03.2026 03:00"), newYork.map(listOf(before, after)).map { it.capturedAt })
    }

    @Test
    fun `when pipeline rejects input then gate gets model credit while classified results credit classifier`() {
        val pipeline = "leaf-gate.onnx:sha256:0123456789abcdef|tomato-classifier.onnx:sha256:fedcba9876543210"
        val rejected = candidate.copy(result = ObservationResult.INPUT_REJECTED, confidence = 0.8125f,
            diseaseId = null, diseaseName = null, modelId = pipeline)
        assertEquals(HistoryObservationUiModel(rejected.id, ObservationResult.INPUT_REJECTED,
            "03.01.2026 08:05", null, 81, "leaf-gate.onnx"), mapper.map(listOf(rejected)).single())
        listOf(ObservationResult.DISEASE_CANDIDATE, ObservationResult.HEALTHY, ObservationResult.UNCERTAIN).forEach { result ->
            val classified = candidate.copy(result = result, modelId = pipeline)
            assertEquals(HistoryObservationUiModel(classified.id, result, "03.01.2026 08:05",
                classified.diseaseName, 88, "tomato-classifier.onnx"), mapper.map(listOf(classified)).single())
        }
    }

    @Test
    fun `when model ID contains multiple package segments then only final name before digest is displayed`() {
        val record = candidate.copy(result = ObservationResult.UNCERTAIN, diseaseName = null, modelId = "manifest|revision|leaf-lite:sha256:deadbeef")
        assertEquals(HistoryObservationUiModel(record.id, ObservationResult.UNCERTAIN, "03.01.2026 08:05", null, 88, "leaf-lite"), mapper.map(listOf(record)).single())
        assertEquals(emptyList(), mapper.map(emptyList()))
    }
}
