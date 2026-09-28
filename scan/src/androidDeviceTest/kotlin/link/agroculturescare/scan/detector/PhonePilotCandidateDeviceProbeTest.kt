package link.agroculturescare.scan.detector

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.BitmapFactory
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.FloatBuffer
import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import link.agroculturescare.scan.domain.DiseaseClassification
import link.agroculturescare.scan.domain.LeafDetectionResult
import link.agroculturescare.scan.flow.ScanEffect
import link.agroculturescare.scan.flow.ScanStatus
import link.agroculturescare.scan.flow.ScanUIEvent
import link.agroculturescare.scan.flow.ScanViewModel
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in parity probe. It does not change the app's production classifier or start RAG. */
@RunWith(AndroidJUnit4::class)
class PhonePilotCandidateDeviceProbeTest {
    @Test
    fun candidatePhotoStartsRagOnlyAfterOneConfirmation() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(File(context.filesDir, TOMATO_MODEL_DIRECTORY), "phone_pilot")
        val photo = File(directory, "photo/late_blight/late-blight-on-tomato-global-eng-1.jpg")
        assumeTrue("Нужен отдельный тестовый снимок: ${photo.absolutePath}", photo.isFile)

        val bitmap = assertNotNull(BitmapFactory.decodeFile(photo.absolutePath))
        val modelResult = try {
            OnnxTomatoLeafGate.fromFile(context).use { gate ->
                assertTrue(gate.evaluate(bitmap).supported)
            }
            OnnxLeafDetector.fromFile(
                context, "$TOMATO_MODEL_DIRECTORY/phone_pilot",
                "tomato9_phone_pilot_int8_qdq.onnx"
            ).use { classifier -> classifier.detect(bitmap) }
        } finally {
            bitmap.recycle()
        }
        assertTrue(modelResult is DiseaseClassification.Disease)

        val viewModel = ScanViewModel()
        viewModel.onCaptureRequested { true }
        viewModel.onUIEvent(
            ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.Disease(modelResult.detection))
        )
        assertEquals(ScanStatus.Candidate, viewModel.viewState.value.status)
        assertEquals(null, withTimeoutOrNull(100) { viewModel.effects.first() })

        viewModel.onUIEvent(ScanUIEvent.OnConfirmCandidate)
        viewModel.onUIEvent(ScanUIEvent.OnConfirmCandidate)
        assertEquals(ScanStatus.Diagnosing, viewModel.viewState.value.status)
        assertEquals(ScanEffect.DiagnoseDisease(modelResult.detection.name), viewModel.effects.first())
        assertEquals(null, withTimeoutOrNull(100) { viewModel.effects.first() })
    }

    @Test
    fun candidateMatchesHostOnPreviouslySavedCameraCrop() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(File(context.filesDir, TOMATO_MODEL_DIRECTORY), "phone_pilot")
        val model = File(directory, "tomato9_phone_pilot_int8_qdq.onnx")
        val crop = File(directory, "scan-last-classifier.png")
        assumeTrue("Скопируйте кандидата и отладочный crop в ${directory.absolutePath}",
            model.isFile && crop.isFile)
        assertEquals(
            "da504e0d0415445adeee3bd4356d93a329b9db2b8680cfd9d47f96135eb64719",
            model.sha256(), "Используется другой INT8-кандидат"
        )
        assertEquals(
            "a4513938e29eda2b0e5c708d2d3a413f1add87eee74816cf660b3953f7606e7b",
            crop.sha256(), "Нужен именно сохранённый CameraX-crop"
        )

        val bitmap = assertNotNull(BitmapFactory.decodeFile(crop.absolutePath))
        try {
            val environment = OrtEnvironment.getEnvironment()
            environment.createSession(model.absolutePath, OrtSession.SessionOptions()).use { session ->
                val probabilities = OnnxTensor.createTensor(
                    environment, FloatBuffer.wrap(preprocess(bitmap)), longArrayOf(1, 3, 224, 224)
                ).use { tensor ->
                    session.run(mapOf("images" to tensor)).use { result ->
                        @Suppress("UNCHECKED_CAST")
                        (result[0].value as Array<FloatArray>)[0].copyOf()
                    }
                }
                assertEquals(9, probabilities.size)
                assertEquals(2, probabilities.indices.maxBy { probabilities[it] })
                assertEquals(0.99698985f, probabilities[2], 0.001f)
                assertEquals(0.00230987f, probabilities[8], 0.001f)
                // Паритет подтверждает тот же ложный диагноз на этом кадре, а не качество модели.
                println("PHONE_PILOT_ANDROID_PARITY ${probabilities.contentToString()}")
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun comparesBaselineAndCandidateOnBundledExploratoryPhotos() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(File(context.filesDir, TOMATO_MODEL_DIRECTORY), "phone_pilot")
        val photoRoot = File(directory, "photo")
        val supported = setOf("jpg", "jpeg", "png", "webp")
        val photos = photoRoot.walkTopDown()
            .filter { it.isFile && it.extension.lowercase() in supported }
            .sortedBy { it.relativeTo(photoRoot).path }
            .toList()
        assumeTrue("Скопируйте exploratory photo/ в ${photoRoot.absolutePath}", photos.isNotEmpty())
        assertEquals(12, photos.size, "Ожидались только 4 healthy + 8 late_blight интернет-фото")

        OnnxTomatoLeafGate.fromFile(context).use { gate ->
            OnnxLeafDetector.fromFile(context).use { baseline ->
                OnnxLeafDetector.fromFile(
                    context, "$TOMATO_MODEL_DIRECTORY/phone_pilot",
                    "tomato9_phone_pilot_int8_qdq.onnx"
                ).use { candidate ->
                    photos.forEach { photo ->
                        val bitmap = assertNotNull(BitmapFactory.decodeFile(photo.absolutePath))
                        try {
                            val suitability = gate.evaluate(bitmap)
                            val outcome = if (suitability.supported) {
                                "baseline=${baseline.detect(bitmap)} candidate=${candidate.detect(bitmap)}"
                            } else {
                                "baseline=NOT_RUN candidate=NOT_RUN"
                            }
                            Log.i(
                                "PhonePilotProbe",
                                "${photo.relativeTo(photoRoot).path}: gate=${suitability.probability} $outcome"
                            )
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
            }
        }
    }
}

private fun File.sha256(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().buffered().use { source ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = source.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
