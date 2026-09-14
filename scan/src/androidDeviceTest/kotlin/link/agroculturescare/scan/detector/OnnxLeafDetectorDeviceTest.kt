package link.agroculturescare.scan.detector

import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import link.agroculturescare.scan.domain.DetectedDisease
import link.agroculturescare.scan.domain.DetectionStabilizer
import org.json.JSONArray
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

private val EXPECTED_KNOWLEDGE_ENTRIES = listOf(
    "Бактериальная пятнистость",
    "Бурая пятнистость пасленовых",
    "Фитофтороз (фитофторозная гниль) пасленовых",
    "Бурая пятнистость листьев томата (синоним: кладоспориоз)",
    "Септориозная пятнистость листьев",
    "Мишенеобразная пятнистость",
    "Желтая курчавость листьев томата",
    "Мозаика томата (синоним: табачная мозаика)",
    "Здоровый лист"
)

@RunWith(AndroidJUnit4::class)
class OnnxLeafDetectorDeviceTest {

    @Test
    fun appliesConfidenceThresholdAndHealthyRule() {
        val accepted = detectionFromProbabilities(floatArrayOf(0.90f, 0.01f, 0.01f, 0.01f, 0.01f, 0.01f, 0.01f, 0.01f, 0.03f))
        assertNotNull(accepted)
        assertEquals(EXPECTED_KNOWLEDGE_ENTRIES[0], accepted.name)
        assertNull(detectionFromProbabilities(floatArrayOf(0.899f, 0.02f, 0.01f, 0.01f, 0.01f, 0.01f, 0.01f, 0.01f, 0.028f)))
        assertNull(detectionFromProbabilities(floatArrayOf(0.01f, 0.01f, 0.01f, 0.01f, 0.01f, 0.01f, 0.01f, 0.01f, 0.92f)))
    }

    @Test
    fun requiresThreeMatchingFramesBeforeOfferingDiagnosis() {
        val stabilizer = DetectionStabilizer(requiredMatches = 3)
        val bacterial = DetectedDisease("Бактериальная пятнистость", 0.95f)
        val lateBlight = DetectedDisease("Фитофтороз", 0.96f)

        assertNull(stabilizer.accept(bacterial))
        assertNull(stabilizer.accept(bacterial))
        assertEquals(bacterial, stabilizer.accept(bacterial))
        assertNull(stabilizer.accept(lateBlight))
        assertNull(stabilizer.accept(null))
        assertNull(stabilizer.accept(lateBlight))
    }

    @Test
    fun classifiesReferenceImagesAndDoesNotDiagnoseHealthyLeaves() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.filesDir, TOMATO_MODEL_DIRECTORY)
        val model = File(directory, TOMATO_MODEL_FILE)
        val referencesFile = File(directory, "reference_outputs.json")
        val imagesDirectory = File(directory, "reference_images")
        assumeTrue(
            "Ручная device-проверка требует tomato9 model/reference в ${directory.absolutePath}",
            model.exists() && referencesFile.exists() && imagesDirectory.isDirectory
        )

        val references = JSONArray(referencesFile.readText())
        OnnxLeafDetector.fromFile(context).use { detector ->
            repeat(references.length()) { index ->
                val reference = references.getJSONObject(index)
                val classIndex = reference.getInt("onnx_top1")
                val imageFile = reference.getString("image_file")
                val bitmap = assertNotNull(BitmapFactory.decodeFile(File(imagesDirectory, imageFile).absolutePath))
                val detection = detector.detect(bitmap)
                bitmap.recycle()

                if (classIndex == 8) {
                    assertNull(detection, "$imageFile: healthy не должен запускать disease RAG")
                } else {
                    assertNotNull(detection, "$imageFile: уверенная болезнь потеряна threshold-фильтром")
                    assertEquals(EXPECTED_KNOWLEDGE_ENTRIES[classIndex], detection.name, imageFile)
                    assertTrue(detection.confidence >= 0.90f, "$imageFile: ${detection.confidence}")
                }
            }
        }
    }
}
