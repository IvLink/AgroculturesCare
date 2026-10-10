package link.agroculturescare.scan.detector

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import java.io.File
import java.nio.FloatBuffer
import java.security.MessageDigest
import kotlin.math.round
import link.agroculturescare.scan.scaledToShortestEdge
import link.agroculturescare.scan.domain.LeafImage
import link.agroculturescare.scan.domain.LeafSuitability
import link.agroculturescare.scan.domain.LeafSuitabilityGate

const val TOMATO_LEAF_GATE_FILE = "tomato_leaf_gate_v4_yolo26n_cls_fp32.onnx"

private const val GATE_INPUT_NAME = "images"
private const val GATE_OUTPUT_NAME = "output0"
private const val GATE_IMAGE_SIZE = 160
private const val SUPPORTED_CLASS_INDEX = 1
private const val SUPPORTED_PROBABILITY_THRESHOLD = 0.46f
private const val EXPECTED_MODEL_SHA256 =
    "67657bba6ef918578b19c7d41221740e30f70639704ba81d43391aca381921e9"
private const val TAG = "OnnxTomatoLeafGate"

/** Проверяет только пригодность кадра томатного листа, но не поддержку конкретной болезни. */
class OnnxTomatoLeafGate private constructor(
    private val session: OrtSession,
    private val environment: OrtEnvironment,
    override val modelId: String,
) : LeafSuitabilityGate, AutoCloseable {

    init {
        check(GATE_INPUT_NAME in session.inputNames) {
            "В leaf-gate ONNX нет входа $GATE_INPUT_NAME: ${session.inputNames}"
        }
        check(GATE_OUTPUT_NAME in session.outputNames) {
            "В leaf-gate ONNX нет выхода $GATE_OUTPUT_NAME: ${session.outputNames}"
        }
    }

    override fun evaluate(image: LeafImage): LeafSuitability =
        evaluate(gatePreprocess(image.centerCropArgb(GATE_IMAGE_SIZE)))

    internal fun evaluate(bitmap: Bitmap): LeafSuitability = evaluate(gatePreprocess(bitmap))

    private fun evaluate(input: FloatArray): LeafSuitability {
        val probabilities = OnnxTensor.createTensor(
            environment,
            FloatBuffer.wrap(input),
            longArrayOf(1, 3, GATE_IMAGE_SIZE.toLong(), GATE_IMAGE_SIZE.toLong())
        ).use { tensor ->
            session.run(mapOf(GATE_INPUT_NAME to tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                (result[0].value as Array<FloatArray>)[0].copyOf()
            }
        }
        return leafSuitabilityFromProbabilities(probabilities)
    }

    override fun close() = session.close()

    companion object {
        fun fromFile(
            context: Context,
            directoryName: String = TOMATO_MODEL_DIRECTORY,
            modelFileName: String = TOMATO_LEAF_GATE_FILE
        ): OnnxTomatoLeafGate {
            val modelFile = File(File(context.filesDir, directoryName), modelFileName)
            check(modelFile.exists()) { "Нет модели leaf-gate: ${modelFile.absolutePath}" }
            val actualSha256 = modelFile.sha256()
            check(actualSha256 == EXPECTED_MODEL_SHA256) {
                "Неверный SHA-256 leaf-gate: $actualSha256"
            }
            val environment = OrtEnvironment.getEnvironment()
            val session = environment.createSession(modelFile.absolutePath, OrtSession.SessionOptions())
            return try {
                OnnxTomatoLeafGate(session, environment, "$modelFileName:sha256:$actualSha256")
            } catch (error: Throwable) {
                session.close()
                throw error
            }
        }

        fun fromFileOrNull(context: Context): OnnxTomatoLeafGate? {
            val modelFile = File(File(context.filesDir, TOMATO_MODEL_DIRECTORY), TOMATO_LEAF_GATE_FILE)
            if (!modelFile.exists()) {
                Log.w(TAG, "Нет ${modelFile.absolutePath}; автоматическая диагностика отключена")
                return null
            }
            return runCatching { fromFile(context) }
                .onFailure { Log.e(TAG, "Не удалось загрузить ${modelFile.absolutePath}", it) }
                .getOrNull()
        }
    }
}

internal fun leafSuitabilityFromProbabilities(probabilities: FloatArray): LeafSuitability {
    check(probabilities.size == 2) {
        "Leaf-gate должен вернуть 2 вероятности, получено ${probabilities.size}"
    }
    val supportedProbability = probabilities[SUPPORTED_CLASS_INDEX]
    return LeafSuitability(
        supported = supportedProbability >= SUPPORTED_PROBABILITY_THRESHOLD,
        probability = supportedProbability
    )
}

internal fun gatePreprocess(bitmap: Bitmap): FloatArray {
    val (resizedWidth, resizedHeight) = scaledToShortestEdge(
        bitmap.width, bitmap.height, GATE_IMAGE_SIZE
    )
    val resized = Bitmap.createScaledBitmap(bitmap, resizedWidth, resizedHeight, true)
    val pixels = IntArray(GATE_IMAGE_SIZE * GATE_IMAGE_SIZE)
    resized.getPixels(
        pixels,
        0,
        GATE_IMAGE_SIZE,
        round((resizedWidth - GATE_IMAGE_SIZE) / 2.0).toInt(),
        round((resizedHeight - GATE_IMAGE_SIZE) / 2.0).toInt(),
        GATE_IMAGE_SIZE,
        GATE_IMAGE_SIZE
    )
    if (resized !== bitmap) resized.recycle()
    return gatePreprocess(pixels)
}

internal fun gatePreprocess(pixels: IntArray): FloatArray {
    val planeSize = GATE_IMAGE_SIZE * GATE_IMAGE_SIZE
    require(pixels.size == planeSize) {
        "Leaf-gate ожидает $planeSize RGB-пикселей, получено ${pixels.size}"
    }
    val input = FloatArray(3 * planeSize)
    pixels.forEachIndexed { index, pixel ->
        input[index] = ((pixel ushr 16) and 0xff) / 255f
        input[planeSize + index] = ((pixel ushr 8) and 0xff) / 255f
        input[2 * planeSize + index] = (pixel and 0xff) / 255f
    }
    return input
}

private fun File.sha256(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().buffered().use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { byte ->
        "%02x".format(byte.toInt() and 0xff)
    }
}
