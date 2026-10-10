package link.agroculturescare.scan.detector

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import link.agroculturescare.scan.domain.DetectedDisease
import link.agroculturescare.scan.domain.DiseaseClassifier
import link.agroculturescare.scan.domain.DiseaseClassification
import link.agroculturescare.scan.domain.LeafDetectionResult
import link.agroculturescare.scan.domain.LeafImage
import link.agroculturescare.scan.domain.LeafSuitability
import link.agroculturescare.scan.domain.LeafSuitabilityGate

class GatedLeafDetectorTest {

    private val image = LeafImage { size -> IntArray(size * size) }

    @Test
    fun rejectedInputNeverReachesDiseaseClassifier() {
        var classifierCalled = false
        val detector = GatedLeafDetector(
            gate = LeafSuitabilityGate {
                LeafSuitability(supported = false, probability = 0.2f)
            },
            classifier = DiseaseClassifier {
                classifierCalled = true
                DiseaseClassification.Disease(DetectedDisease("Фитофтороз", 0.99f))
            }
        )

        val result = detector.detect(image)

        assertEquals(LeafDetectionResult.InputRejected(0.2f), result)
        assertFalse(classifierCalled)
    }

    @Test
    fun supportedInputReturnsDiseaseClassifierResult() {
        val disease = DetectedDisease("Фитофтороз", 0.99f, "late_blight")
        val detector = GatedLeafDetector(
            gate = LeafSuitabilityGate {
                LeafSuitability(supported = true, probability = 0.8f)
            },
            classifier = DiseaseClassifier { DiseaseClassification.Disease(disease) }
        )

        assertEquals(LeafDetectionResult.Disease(disease), detector.detect(image))
    }

    @Test
    fun supportedInputWithoutConfidentDiseaseReturnsUncertain() {
        val detector = GatedLeafDetector(
            gate = LeafSuitabilityGate {
                LeafSuitability(supported = true, probability = 0.8f)
            },
            classifier = DiseaseClassifier { DiseaseClassification.Uncertain(0.73f) }
        )

        assertEquals(LeafDetectionResult.Uncertain(0.73f), detector.detect(image))
    }

    @Test
    fun supportedHealthyLeafDoesNotBecomeDisease() {
        val detector = GatedLeafDetector(
            gate = LeafSuitabilityGate { LeafSuitability(true, 0.95f) },
            classifier = DiseaseClassifier { DiseaseClassification.Healthy(0.92f) }
        )
        assertEquals(LeafDetectionResult.Healthy(0.92f), detector.detect(image))
    }

    @Test
    fun pipelineIdentityIncludesBothModelDigestsAndClassifierReceivesTheSameCapturedImage() {
        val calls = mutableListOf<String>()
        val gate = object : LeafSuitabilityGate {
            override val modelId = "gate.onnx:sha256:gate-fixture-digest"
            override fun evaluate(image: LeafImage): LeafSuitability {
                assertSame(this@GatedLeafDetectorTest.image, image)
                calls += "gate"
                return LeafSuitability(true, 0.8125f)
            }
        }
        val classifier = object : DiseaseClassifier {
            override val modelId = "classifier.onnx:sha256:classifier-fixture-digest"
            override fun detect(image: LeafImage): DiseaseClassification {
                assertSame(this@GatedLeafDetectorTest.image, image)
                calls += "classifier"
                return DiseaseClassification.Healthy(0.9375f)
            }
        }
        val detector = GatedLeafDetector(gate, classifier)
        assertEquals("gate.onnx:sha256:gate-fixture-digest|classifier.onnx:sha256:classifier-fixture-digest", detector.modelId)
        assertEquals(LeafDetectionResult.Healthy(0.9375f), detector.detect(image))
        assertEquals(listOf("gate", "classifier"), calls)
    }

    @Test
    fun nullableAndZeroClassifierScoresArePropagatedWithoutSubstitutingGateScore() {
        listOf(null, 0f).forEach { score ->
            val gate = LeafSuitabilityGate { LeafSuitability(true, 0.95f) }
            assertEquals(LeafDetectionResult.Healthy(score), GatedLeafDetector(gate, DiseaseClassifier { DiseaseClassification.Healthy(score) }).detect(image))
            assertEquals(LeafDetectionResult.Uncertain(score), GatedLeafDetector(gate, DiseaseClassifier { DiseaseClassification.Uncertain(score) }).detect(image))
        }
    }

    @Test
    fun gateAcceptsSupportedClassAtFrozenThreshold() {
        assertFalse(leafSuitabilityFromProbabilities(floatArrayOf(0.55f, 0.459f)).supported)
        assertTrue(leafSuitabilityFromProbabilities(floatArrayOf(0.54f, 0.46f)).supported)
        assertEquals(0.459f, leafSuitabilityFromProbabilities(floatArrayOf(0.55f, 0.459f)).probability)
        assertEquals(0.46f, leafSuitabilityFromProbabilities(floatArrayOf(0.54f, 0.46f)).probability)
    }

    @Test
    fun incompletePipelineClosesLoadedModelAndDisablesDetection() {
        var gateCloseCalls = 0
        var classifierCloseCalls = 0

        val resources = createLeafDetectorResources(
            gate = LeafSuitabilityGate { LeafSuitability(true, 0.9f) },
            classifier = null,
            closeGate = { gateCloseCalls++ },
            closeClassifier = { classifierCloseCalls++ }
        )

        assertIs<LeafDetectionResult.ModelUnavailable>(resources.detector.detect(image))
        assertEquals(1, gateCloseCalls)
        assertEquals(0, classifierCloseCalls)

        resources.close()

        assertEquals(1, gateCloseCalls)
        assertEquals(0, classifierCloseCalls)

        val classifierOnlyResources = createLeafDetectorResources(
            gate = null,
            classifier = DiseaseClassifier { DiseaseClassification.Uncertain() },
            closeGate = { gateCloseCalls++ },
            closeClassifier = { classifierCloseCalls++ }
        )

        assertIs<LeafDetectionResult.ModelUnavailable>(classifierOnlyResources.detector.detect(image))
        assertEquals(1, gateCloseCalls)
        assertEquals(1, classifierCloseCalls)
    }

    @Test
    fun completePipelineKeepsBothModelsUntilAnalyzerCloses() {
        var gateCloseCalls = 0
        var classifierCloseCalls = 0
        val resources = createLeafDetectorResources(
            gate = LeafSuitabilityGate { LeafSuitability(true, 0.9f) },
            classifier = DiseaseClassifier { DiseaseClassification.Uncertain() },
            closeGate = { gateCloseCalls++ },
            closeClassifier = { classifierCloseCalls++ }
        )

        assertEquals(0, gateCloseCalls)
        assertEquals(0, classifierCloseCalls)

        resources.close()

        assertEquals(1, gateCloseCalls)
        assertEquals(1, classifierCloseCalls)
    }
}
