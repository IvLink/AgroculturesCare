package link.agroculturescare.scan.detector

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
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
        val disease = DetectedDisease("Фитофтороз", 0.99f)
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
            classifier = DiseaseClassifier { DiseaseClassification.Uncertain }
        )

        assertIs<LeafDetectionResult.Uncertain>(detector.detect(image))
    }

    @Test
    fun supportedHealthyLeafDoesNotBecomeDisease() {
        val detector = GatedLeafDetector(
            gate = LeafSuitabilityGate { LeafSuitability(true, 0.95f) },
            classifier = DiseaseClassifier { DiseaseClassification.Healthy }
        )
        assertEquals(LeafDetectionResult.Healthy, detector.detect(image))
    }

    @Test
    fun gateAcceptsSupportedClassAtFrozenThreshold() {
        assertFalse(leafSuitabilityFromProbabilities(floatArrayOf(0.55f, 0.459f)).supported)
        assertTrue(leafSuitabilityFromProbabilities(floatArrayOf(0.54f, 0.46f)).supported)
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
            classifier = DiseaseClassifier { DiseaseClassification.Uncertain },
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
            classifier = DiseaseClassifier { DiseaseClassification.Uncertain },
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
