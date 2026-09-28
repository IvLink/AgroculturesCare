package link.agroculturescare.scan.detector

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.math.round
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import link.agroculturescare.query.QueryBuilder
import link.agroculturescare.scan.domain.LeafDetectionResult
import link.agroculturescare.scan.domain.LeafImage
import link.agroculturescare.scan.flow.ScanEffect
import link.agroculturescare.scan.flow.ScanStatus
import link.agroculturescare.scan.flow.ScanUIEvent
import link.agroculturescare.scan.flow.ScanViewModel
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val LATE_BLIGHT_ENTRY = "Фитофтороз (фитофторозная гниль) пасленовых"
private const val HEALTHY_REFERENCE = "sample_24_healthy_01970d29ad6413d6_01.jpg"
private const val LATE_BLIGHT_REFERENCE = "sample_06_Late_blight_0236bd455d6b87c4_01.jpg"

/** Проверяет производственную связку gate → classifier → событие до входа в RAG. */
@RunWith(AndroidJUnit4::class)
class GatedReferenceFlowDeviceTest {
    @Test
    fun healthyNeverProducesDiagnosisButLateBlightProducesExactlyOneQuery() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.filesDir, TOMATO_MODEL_DIRECTORY)
        val references = File(directory, "reference_images")
        assumeTrue(
            "Для device-проверки нужны frozen ONNX и эталонные JPEG в ${directory.absolutePath}",
            File(directory, TOMATO_LEAF_GATE_FILE).exists() &&
                File(directory, TOMATO_MODEL_FILE).exists() &&
                File(references, HEALTHY_REFERENCE).exists() &&
                File(references, LATE_BLIGHT_REFERENCE).exists()
        )

        OnnxTomatoLeafGate.fromFile(context).use { gate ->
            OnnxLeafDetector.fromFile(context).use { classifier ->
                val detector = GatedLeafDetector(gate, classifier)

                val healthyResult = detectReference(detector, File(references, HEALTHY_REFERENCE))
                assertEquals(LeafDetectionResult.Healthy, healthyResult)
                val healthyViewModel = ScanViewModel()
                healthyViewModel.onCaptureRequested { true }
                healthyViewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(healthyResult))
                assertEquals(ScanStatus.Healthy, healthyViewModel.viewState.value.status)
                assertNull(withTimeoutOrNull(200) { healthyViewModel.effects.first() })

                val diseaseResult = detectReference(detector, File(references, LATE_BLIGHT_REFERENCE))
                assertTrue(diseaseResult is LeafDetectionResult.Disease)
                assertEquals(LATE_BLIGHT_ENTRY, diseaseResult.detection.name)
                val defaultViewModel = ScanViewModel()
                defaultViewModel.onCaptureRequested { true }
                defaultViewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(diseaseResult))
                assertEquals(ScanStatus.Candidate, defaultViewModel.viewState.value.status)
                assertEquals(diseaseResult.detection, defaultViewModel.viewState.value.candidate)
                assertNull(withTimeoutOrNull(200) { defaultViewModel.effects.first() })

                // Opt-in проверяет техническую связку, выключенную в обычном приложении.
                val diseaseViewModel = ScanViewModel(automaticDiagnosisEnabled = true)
                diseaseViewModel.onCaptureRequested { true }
                diseaseViewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(diseaseResult))
                diseaseViewModel.onUIEvent(ScanUIEvent.OnFrameAnalyzed(diseaseResult))
                assertEquals(ScanStatus.Diagnosing, diseaseViewModel.viewState.value.status)
                val effect = assertIs<ScanEffect.DiagnoseDisease>(
                    withTimeout(2_000) { diseaseViewModel.effects.first() }
                )
                assertEquals(ScanEffect.DiagnoseDisease(LATE_BLIGHT_ENTRY), effect)
                assertNull(withTimeoutOrNull(200) { diseaseViewModel.effects.first() })
                assertEquals(
                    "$LATE_BLIGHT_ENTRY: симптомы, возбудитель, условия развития и меры борьбы",
                    QueryBuilder.diagnosisQuery(effect.disease)
                )
                println("REFERENCE_FLOW healthy=no RAG; late_blight=${effect.disease}; one query")
            }
        }
    }

    private fun detectReference(detector: GatedLeafDetector, file: File): LeafDetectionResult {
        val bitmap = assertNotNull(BitmapFactory.decodeFile(file.absolutePath))
        return try {
            detector.detect(LeafImage { size -> bitmap.centerCropArgb(size) })
        } finally {
            bitmap.recycle()
        }
    }
}

private fun Bitmap.centerCropArgb(size: Int): IntArray {
    val scale = size.toDouble() / minOf(width, height)
    val resizedWidth = (width * scale).toInt()
    val resizedHeight = (height * scale).toInt()
    val resized = Bitmap.createScaledBitmap(this, resizedWidth, resizedHeight, true)
    return try {
        IntArray(size * size).also { pixels ->
            resized.getPixels(
                pixels, 0, size,
                round((resizedWidth - size) / 2.0).toInt(),
                round((resizedHeight - size) / 2.0).toInt(),
                size, size
            )
        }
    } finally {
        if (resized !== this) resized.recycle()
    }
}
