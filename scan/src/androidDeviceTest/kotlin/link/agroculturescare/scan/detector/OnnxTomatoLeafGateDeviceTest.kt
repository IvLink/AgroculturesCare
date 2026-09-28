package link.agroculturescare.scan.detector

import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.json.JSONArray
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val GATE_REFERENCES_DIRECTORY = "leaf_gate_v4"
private const val MAX_REFERENCE_PROBABILITY_DIFFERENCE = 0.01f
private const val MAX_MEAN_INFERENCE_MILLIS = 250.0

@RunWith(AndroidJUnit4::class)
class OnnxTomatoLeafGateDeviceTest {

    @Test
    fun matchesExportedReferencesAndHasInteractiveLatency() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val modelDirectory = File(context.filesDir, TOMATO_MODEL_DIRECTORY)
        val referencesDirectory = File(modelDirectory, GATE_REFERENCES_DIRECTORY)
        val model = File(modelDirectory, TOMATO_LEAF_GATE_FILE)
        val referencesFile = File(referencesDirectory, "reference_outputs.json")
        val imagesDirectory = File(referencesDirectory, "reference_images")
        assumeTrue(
            "Ручная device-проверка требует leaf-gate model/reference в ${modelDirectory.absolutePath}",
            model.exists() && referencesFile.exists() && imagesDirectory.isDirectory
        )

        val references = JSONArray(referencesFile.readText())
        OnnxTomatoLeafGate.fromFile(context).use { gate ->
            repeat(references.length()) { index ->
                val reference = references.getJSONObject(index)
                val imageFile = reference.getString("image_file")
                val expectedSupported = reference.getString("expected_label") == "supported"
                val expectedProbability = reference.getDouble("onnx_supported_probability").toFloat()
                val bitmap = assertNotNull(
                    BitmapFactory.decodeFile(File(imagesDirectory, imageFile).absolutePath)
                )
                val actual = gate.evaluate(bitmap)
                bitmap.recycle()

                assertEquals(expectedSupported, expectedProbability >= 0.46f, "$imageFile export contract")
                assertEquals(expectedSupported, actual.supported, imageFile)
                assertTrue(
                    abs(expectedProbability - actual.probability) <=
                        MAX_REFERENCE_PROBABILITY_DIFFERENCE,
                    "$imageFile: expected=$expectedProbability actual=${actual.probability}"
                )
            }

            val firstImage = references.getJSONObject(0).getString("image_file")
            val benchmarkBitmap = assertNotNull(
                BitmapFactory.decodeFile(File(imagesDirectory, firstImage).absolutePath)
            )
            repeat(5) { gate.evaluate(benchmarkBitmap) }
            val startedAt = SystemClock.elapsedRealtimeNanos()
            repeat(20) { gate.evaluate(benchmarkBitmap) }
            val meanMillis = (SystemClock.elapsedRealtimeNanos() - startedAt) / 20.0 / 1_000_000.0
            benchmarkBitmap.recycle()

            println("Tomato leaf-gate mean inference: $meanMillis ms")
            assertTrue(
                meanMillis < MAX_MEAN_INFERENCE_MILLIS,
                "Leaf-gate слишком медленный: $meanMillis ms"
            )
        }
    }
}
