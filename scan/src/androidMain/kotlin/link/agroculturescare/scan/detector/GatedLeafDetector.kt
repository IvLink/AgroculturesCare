package link.agroculturescare.scan.detector

import link.agroculturescare.scan.domain.DiseaseClassifier
import link.agroculturescare.scan.domain.DiseaseClassification
import link.agroculturescare.scan.domain.LeafDetectionResult
import link.agroculturescare.scan.domain.LeafDetector
import link.agroculturescare.scan.domain.LeafImage
import link.agroculturescare.scan.domain.LeafSuitabilityGate
import link.agroculturescare.scan.domain.NoOpLeafDetector

class GatedLeafDetector(
    private val gate: LeafSuitabilityGate,
    private val classifier: DiseaseClassifier
) : LeafDetector {

    override fun detect(image: LeafImage): LeafDetectionResult {
        val suitability = gate.evaluate(image)
        if (!suitability.supported) {
            return LeafDetectionResult.InputRejected(suitability.probability)
        }
        return when (val result = classifier.detect(image)) {
            is DiseaseClassification.Disease -> LeafDetectionResult.Disease(result.detection)
            DiseaseClassification.Healthy -> LeafDetectionResult.Healthy
            DiseaseClassification.Uncertain -> LeafDetectionResult.Uncertain
        }
    }
}

class LeafDetectorResources internal constructor(
    val detector: LeafDetector,
    private val closeResources: () -> Unit
) : AutoCloseable {
    override fun close() = closeResources()
}

fun createLeafDetectorResources(
    gate: LeafSuitabilityGate?,
    classifier: DiseaseClassifier?,
    closeGate: () -> Unit = {},
    closeClassifier: () -> Unit = {}
): LeafDetectorResources {
    if (gate == null || classifier == null) {
        try {
            if (gate != null) closeGate()
        } finally {
            if (classifier != null) closeClassifier()
        }
        return LeafDetectorResources(NoOpLeafDetector) {}
    }
    return LeafDetectorResources(
        detector = GatedLeafDetector(gate, classifier),
        closeResources = {
            try {
                closeGate()
            } finally {
                closeClassifier()
            }
        }
    )
}
