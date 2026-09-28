package link.agroculturescare.scan.detector

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.FloatBuffer
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Ручной probe: имена папок — гипотеза о метке, не экспертный ground truth. */
@RunWith(AndroidJUnit4::class)
class TomatoPhonePhotosProbeTest {
    @Test
    fun reportsExactSavedCameraCropsForHostParity() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(File(context.filesDir, TOMATO_MODEL_DIRECTORY), "camera")
        val gateCrop = File(directory, "scan-last-gate.png")
        val classifierCrop = File(directory, "scan-last-classifier.png")
        assumeTrue("Нужны два сохранённых CameraX crop в ${directory.absolutePath}",
            gateCrop.exists() && classifierCrop.exists())

        val models = File(context.filesDir, TOMATO_MODEL_DIRECTORY)
        val environment = OrtEnvironment.getEnvironment()
        val gateBitmap = assertNotNull(BitmapFactory.decodeFile(gateCrop.absolutePath))
        val classifierBitmap = assertNotNull(BitmapFactory.decodeFile(classifierCrop.absolutePath))
        try {
            val gateProbabilities = runRawModel(
                environment, File(models, TOMATO_LEAF_GATE_FILE),
                gatePreprocess(gateBitmap), 160
            )
            val diseaseProbabilities = runRawModel(
                environment, File(models, TOMATO_MODEL_FILE),
                preprocess(classifierBitmap), 224
            )
            println("ANDROID_PARITY gate=${gateProbabilities.contentToString()}")
            println("ANDROID_PARITY classifier=${diseaseProbabilities.contentToString()}")
        } finally {
            gateBitmap.recycle()
            classifierBitmap.recycle()
        }
    }

    @Test
    fun reportsGateAndClassifierForPhonePhotos() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(File(context.filesDir, TOMATO_MODEL_DIRECTORY), "photo")
        val supportedFormats = setOf("jpg", "jpeg", "jfif", "png", "webp")
        val photos = directory.walkTopDown()
            .filter { it.isFile && it.extension.lowercase() in supportedFormats }
            .sortedBy { it.relativeTo(directory).path }
            .toList()
        assumeTrue("Для probe нужны фото в ${directory.absolutePath}", photos.isNotEmpty())

        val environment = OrtEnvironment.getEnvironment()
        val model = File(File(context.filesDir, TOMATO_MODEL_DIRECTORY), TOMATO_MODEL_FILE)
        OnnxTomatoLeafGate.fromFile(context).use { gate ->
            OnnxLeafDetector.fromFile(context).use { classifier ->
                environment.createSession(model.absolutePath, OrtSession.SessionOptions()).use { session ->
                    photos.forEach { photo ->
                        val bitmap = assertNotNull(BitmapFactory.decodeFile(photo.absolutePath))
                        try {
                            val suitability = gate.evaluate(bitmap)
                            assertTrue(suitability.probability in 0f..1f, photo.name)
                            val diagnosis = if (suitability.supported) {
                                val probabilities = OnnxTensor.createTensor(
                                    environment,
                                    FloatBuffer.wrap(preprocess(bitmap)),
                                    longArrayOf(1, 3, 224, 224)
                                ).use { tensor ->
                                    session.run(mapOf("images" to tensor)).use { result ->
                                        @Suppress("UNCHECKED_CAST")
                                        (result[0].value as Array<FloatArray>)[0].copyOf()
                                    }
                                }
                                val ranking = probabilities.indices.sortedByDescending { probabilities[it] }
                                "${classifier.detect(bitmap)} " +
                                    "top1=${ranking[0]}:${probabilities[ranking[0]]} " +
                                    "top2=${ranking[1]}:${probabilities[ranking[1]]} " +
                                    "p_healthy=${probabilities[8]}"
                            } else {
                                "NOT_RUN"
                            }
                            println(
                                "PHONE_PHOTO ${photo.relativeTo(directory).path}: " +
                                    "gate_supported=${suitability.supported} " +
                                    "p_supported=${suitability.probability} " +
                                    "classifier=$diagnosis"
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

private fun runRawModel(
    environment: OrtEnvironment,
    modelFile: File,
    input: FloatArray,
    size: Long
): FloatArray = environment.createSession(modelFile.absolutePath, OrtSession.SessionOptions()).use { session ->
    OnnxTensor.createTensor(environment, FloatBuffer.wrap(input), longArrayOf(1, 3, size, size)).use { tensor ->
        session.run(mapOf("images" to tensor)).use { result ->
            @Suppress("UNCHECKED_CAST")
            (result[0].value as Array<FloatArray>)[0].copyOf()
        }
    }
}
