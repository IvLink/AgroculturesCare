package link.agroculturescare.scan.detector

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.round
import link.agroculturescare.scan.scaledToShortestEdge
import link.agroculturescare.scan.domain.DetectedDisease
import link.agroculturescare.scan.domain.DiseaseClassifier
import link.agroculturescare.scan.domain.DiseaseClassification
import link.agroculturescare.scan.domain.LeafImage

const val TOMATO_MODEL_DIRECTORY = "tomato9"
const val TOMATO_MODEL_FILE = "tomato9_yolo26n_cls_int8_qdq.onnx"

private const val INPUT_NAME = "images"
private const val OUTPUT_NAME = "output0"
private const val IMAGE_SIZE = 224
private const val CONFIDENCE_THRESHOLD = 0.90f
private const val HEALTHY_CLASS_INDEX = 8
private const val TAG = "OnnxLeafDetector"

/** Названия записей справочника, а не английские имена классов PlantVillage. */
private val KNOWLEDGE_ENTRIES = listOf(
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
private val CLASS_IDS = listOf("bacterial_spot", "early_blight", "late_blight", "leaf_mold",
    "septoria_leaf_spot", "target_spot", "yellow_leaf_curl_virus", "mosaic_virus", "healthy")

/**
 * Tomato9 inference: upright RGB image -> 224x224 NCHW [0, 1] -> INT8 QDQ ONNX.
 * Softmax уже находится в графе. Неуверенный и healthy результаты не запускают disease RAG.
 */
class OnnxLeafDetector private constructor(
    private val session: OrtSession,
    private val environment: OrtEnvironment,
    override val modelId: String,
) : DiseaseClassifier, AutoCloseable {

    init {
        check(INPUT_NAME in session.inputNames) { "В tomato9 ONNX нет входа $INPUT_NAME: ${session.inputNames}" }
        check(OUTPUT_NAME in session.outputNames) { "В tomato9 ONNX нет выхода $OUTPUT_NAME: ${session.outputNames}" }
    }

    override fun detect(image: LeafImage): DiseaseClassification = detect(preprocess(image))

    internal fun detect(bitmap: Bitmap): DiseaseClassification = detect(preprocess(bitmap))

    private fun detect(input: FloatArray): DiseaseClassification {
        val probabilities = OnnxTensor.createTensor(
            environment,
            FloatBuffer.wrap(input),
            longArrayOf(1, 3, IMAGE_SIZE.toLong(), IMAGE_SIZE.toLong())
        ).use { tensor ->
            session.run(mapOf(INPUT_NAME to tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                (result[0].value as Array<FloatArray>)[0].copyOf()
            }
        }

        return detectionFromProbabilities(probabilities)
    }

    override fun close() = session.close()

    companion object {
        fun fromFile(
            context: Context,
            directoryName: String = TOMATO_MODEL_DIRECTORY,
            modelFileName: String = TOMATO_MODEL_FILE
        ): OnnxLeafDetector {
            val modelFile = File(File(context.filesDir, directoryName), modelFileName)
            check(modelFile.exists()) { "Нет модели tomato9: ${modelFile.absolutePath}" }
            val environment = OrtEnvironment.getEnvironment()
            val session = environment.createSession(modelFile.absolutePath, OrtSession.SessionOptions())
            return try {
                OnnxLeafDetector(session, environment, modelFile.modelIdentity())
            } catch (error: Throwable) {
                session.close()
                throw error
            }
        }

        /** Чистая установка без ручной модели сохраняет доступный пользователю текстовый ввод. */
        fun fromFileOrNull(context: Context): OnnxLeafDetector? {
            val modelFile = File(File(context.filesDir, TOMATO_MODEL_DIRECTORY), TOMATO_MODEL_FILE)
            if (!modelFile.exists()) {
                Log.w(TAG, "Нет ${modelFile.absolutePath}; используется ручной ввод")
                return null
            }
            return runCatching { fromFile(context) }
                .onFailure { Log.e(TAG, "Не удалось загрузить ${modelFile.absolutePath}", it) }
                .getOrNull()
        }
    }
}

internal fun detectionFromProbabilities(probabilities: FloatArray): DiseaseClassification {
    check(probabilities.size == KNOWLEDGE_ENTRIES.size) {
        "Tomato9 должен вернуть ${KNOWLEDGE_ENTRIES.size} вероятностей, получено ${probabilities.size}"
    }
    val classIndex = probabilities.indices.maxBy { probabilities[it] }
    val confidence = probabilities[classIndex]
    check(confidence.isFinite() && confidence in 0f..1f) { "Invalid classifier confidence" }
    if (confidence < CONFIDENCE_THRESHOLD) return DiseaseClassification.Uncertain(confidence)
    if (classIndex == HEALTHY_CLASS_INDEX) return DiseaseClassification.Healthy(confidence)
    return DiseaseClassification.Disease(
        DetectedDisease(name = KNOWLEDGE_ENTRIES[classIndex], confidence = confidence, classId = CLASS_IDS[classIndex])
    )
}

internal fun preprocess(bitmap: Bitmap): FloatArray {
    val (resizedWidth, resizedHeight) = scaledToShortestEdge(
        bitmap.width, bitmap.height, IMAGE_SIZE
    )
    val resized = Bitmap.createScaledBitmap(bitmap, resizedWidth, resizedHeight, true)
    val pixels = IntArray(IMAGE_SIZE * IMAGE_SIZE)
    resized.getPixels(
        pixels,
        0,
        IMAGE_SIZE,
        round((resizedWidth - IMAGE_SIZE) / 2.0).toInt(),
        round((resizedHeight - IMAGE_SIZE) / 2.0).toInt(),
        IMAGE_SIZE,
        IMAGE_SIZE
    )

    if (resized !== bitmap) resized.recycle()
    return preprocess(pixels)
}

private fun preprocess(image: LeafImage): FloatArray = preprocess(image.centerCropArgb(IMAGE_SIZE))

internal fun preprocess(pixels: IntArray): FloatArray {
    val planeSize = IMAGE_SIZE * IMAGE_SIZE
    require(pixels.size == planeSize) {
        "Tomato9 ожидает $planeSize RGB-пикселей, получено ${pixels.size}"
    }
    val input = FloatArray(3 * planeSize)
    pixels.forEachIndexed { index, pixel ->
        input[index] = ((pixel ushr 16) and 0xff) / 255f
        input[planeSize + index] = ((pixel ushr 8) and 0xff) / 255f
        input[2 * planeSize + index] = (pixel and 0xff) / 255f
    }
    return input
}
