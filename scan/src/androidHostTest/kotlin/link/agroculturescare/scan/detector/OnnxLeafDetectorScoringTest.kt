package link.agroculturescare.scan.detector

import link.agroculturescare.scan.domain.DetectedDisease
import link.agroculturescare.scan.domain.DiseaseClassification
import org.junit.Test
import kotlin.test.*

/** Calls pure probability helpers only: never creates an ORT environment or loads a model. */
internal class OnnxLeafDetectorScoringTest {
    @Test
    fun confidenceThresholdIsInclusiveAndUncertainKeepsTheActualWinningScore() {
        assertEquals(DiseaseClassification.Uncertain(0.899f), detectionFromProbabilities(scores(2, 0.899f)))
        assertEquals(DiseaseClassification.Disease(DetectedDisease("Фитофтороз (фитофторозная гниль) пасленовых", 0.90f, "late_blight")),
            detectionFromProbabilities(scores(2, 0.90f)))
        assertEquals(DiseaseClassification.Uncertain(0.625f), detectionFromProbabilities(scores(8, 0.625f)))
        assertEquals(DiseaseClassification.Healthy(0.9375f), detectionFromProbabilities(scores(8, 0.9375f)))
    }

    @Test
    fun everyDiseaseClassUsesItsCanonicalIdAndKnowledgeNameWithUnroundedConfidence() {
        val ids = listOf("bacterial_spot", "early_blight", "late_blight", "leaf_mold", "septoria_leaf_spot", "target_spot", "yellow_leaf_curl_virus", "mosaic_virus")
        val names = listOf("Бактериальная пятнистость", "Бурая пятнистость пасленовых", "Фитофтороз (фитофторозная гниль) пасленовых",
            "Бурая пятнистость листьев томата (синоним: кладоспориоз)", "Септориозная пятнистость листьев", "Мишенеобразная пятнистость",
            "Желтая курчавость листьев томата", "Мозаика томата (синоним: табачная мозаика)")
        ids.indices.forEach { index ->
            val confidence = 0.912345f + index * 0.005f
            assertEquals(DiseaseClassification.Disease(DetectedDisease(names[index], confidence, ids[index])),
                detectionFromProbabilities(scores(index, confidence)))
        }
    }

    @Test
    fun invalidVectorSizeAndInvalidWinningConfidenceAreRejected() {
        listOf(0, 8, 10).forEach { size -> assertFailsWith<IllegalStateException> { detectionFromProbabilities(FloatArray(size)) } }
        listOf(Float.NaN, Float.POSITIVE_INFINITY, 1.01f).forEach { invalid ->
            assertFailsWith<IllegalStateException> { detectionFromProbabilities(scores(3, invalid)) }
        }
        assertFailsWith<IllegalStateException> { detectionFromProbabilities(FloatArray(9) { -0.1f }) }
    }

    private fun scores(index: Int, confidence: Float) = FloatArray(9) { if (it == index) confidence else 0.001f }
}
