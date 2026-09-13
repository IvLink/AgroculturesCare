package link.agroculturescare.vision

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipFile
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import link.agroculturescare.Probe
import org.json.JSONArray
import org.junit.Test
import org.junit.runner.RunWith

private const val MODEL_DIRECTORY = "tomato9"
private const val FP32_MODEL = "tomato9_yolo26n_cls_fp32.onnx"
private const val INT8_MODEL = "tomato9_yolo26n_cls_int8_qdq.onnx"
private const val FP32_SHA256 = "34d591d0e827e78d68bc5baa511f3a0bff8d3ccd4c9ea7a1cd12942dfa7befcf"
private const val INT8_SHA256 = "7d9e0335e658524b8f74c3e556d18c0e3adbcdfd005f0756113e81c572c160ba"
private const val IMAGE_SIZE = 224
private const val CLASS_COUNT = 9
private const val WARM_RUNS = 50
private const val TAG = "TomatoBenchmark"

/**
 * Ручная device-проба двух экспортов классификатора. Все входные файлы кладутся в
 * filesDir/tomato9, чтобы модели не раздували APK и один набор можно было прогонять повторно.
 * Результат дублируется в benchmark_result.txt: вывод instrumented-теста теряется при убийстве
 * процесса или обрезается Gradle, а файл можно забрать через run-as.
 */
@Probe
@RunWith(AndroidJUnit4::class)
class TomatoClassifierBenchmarkProbeTest {

    @Test
    fun comparesFp32AndInt8OnReferenceInputs() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.filesDir, MODEL_DIRECTORY)
        val fp32File = File(directory, FP32_MODEL)
        val int8File = File(directory, INT8_MODEL)
        val referencesFile = File(directory, "reference_outputs.json")
        val inputsFile = File(directory, "reference_inputs_nchw_float32.npz")
        val imagesDirectory = File(directory, "reference_images")

        listOf(fp32File, int8File, referencesFile, inputsFile, imagesDirectory).forEach { file ->
            check(file.exists()) { "Нет benchmark-артефакта: ${file.absolutePath}" }
        }
        assertEquals(FP32_SHA256, sha256(fp32File), "FP32-модель повреждена при доставке")
        assertEquals(INT8_SHA256, sha256(int8File), "INT8-модель повреждена при доставке")

        val references = readReferences(referencesFile)
        val inputs = readNpz(inputsFile, references.map { it.sampleId })
        assertEquals(references.size, inputs.size)

        val report = Report(File(directory, "benchmark_result.txt"))
        report.line("device=${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, sdk=${android.os.Build.VERSION.SDK_INT}")
        report.line("runtime=onnxruntime-android 1.29.0, warm_runs=$WARM_RUNS")
        report.line("reference_samples=${references.size}")

        val preprocessing = measurePreprocessing(imagesDirectory, references, inputs)
        report.line(
            "preprocess: mean=${preprocessing.meanMs.format(3)}ms, " +
                "p50=${preprocessing.p50Ms.format(3)}ms, p90=${preprocessing.p90Ms.format(3)}ms, " +
                "tensor_max_abs_diff=${preprocessing.maxAbsDifference.format(8)}"
        )

        val environment = OrtEnvironment.getEnvironment()
        val fp32 = benchmarkModel(environment, fp32File, inputs, preprocessing.inputs, references, report)
        forceGc()
        val int8 = benchmarkModel(environment, int8File, inputs, preprocessing.inputs, references, report)

        val agreement = inputs.indices.count { fp32.outputs[it].argmax() == int8.outputs[it].argmax() }
        var probabilityAbsoluteDifference = 0.0
        var probabilityMaximumDifference = 0f
        var probabilityCount = 0
        for (sample in inputs.indices) {
            for (classIndex in 0 until CLASS_COUNT) {
                val difference = kotlin.math.abs(fp32.outputs[sample][classIndex] - int8.outputs[sample][classIndex])
                probabilityAbsoluteDifference += difference
                probabilityMaximumDifference = maxOf(probabilityMaximumDifference, difference)
                probabilityCount++
            }
        }
        report.line(
            "fp32_vs_int8: top1_agreement=$agreement/${inputs.size}, " +
                "mean_abs_diff=${(probabilityAbsoluteDifference / probabilityCount).format(8)}, " +
                "max_abs_diff=${probabilityMaximumDifference.format(8)}"
        )
        report.finish()

        assertTrue(
            fp32.referenceMaximumDifference <= 1e-4f,
            "FP32 Android output расходится с Python reference: ${fp32.referenceMaximumDifference}"
        )
        assertEquals(references.size, fp32.referenceTop1Matches, "FP32 top-1 расходится с reference")
        assertTrue(
            int8.outputs.all { output -> kotlin.math.abs(output.sum() - 1f) <= 1e-4f },
            "INT8 output не является распределением вероятностей"
        )
    }
}

private data class Reference(
    val sampleId: String,
    val imageFile: String,
    val top1: Int,
    val probabilities: FloatArray
)

private data class PreprocessingMetrics(
    val meanMs: Double,
    val p50Ms: Double,
    val p90Ms: Double,
    val maxAbsDifference: Float,
    val inputs: List<FloatArray>
)

private data class ModelMetrics(
    val outputs: List<FloatArray>,
    val referenceMaximumDifference: Float,
    val referenceTop1Matches: Int
)

private fun readReferences(file: File): List<Reference> {
    val array = JSONArray(file.readText())
    return List(array.length()) { index ->
        val item = array.getJSONObject(index)
        val probabilitiesJson = item.getJSONArray("onnx_probabilities")
        Reference(
            sampleId = item.getString("sample_id"),
            imageFile = item.getString("image_file"),
            top1 = item.getInt("onnx_top1"),
            probabilities = FloatArray(probabilitiesJson.length()) { probabilitiesJson.getDouble(it).toFloat() }
        )
    }
}

private fun readNpz(file: File, sampleIds: List<String>): List<FloatArray> = ZipFile(file).use { zip ->
    sampleIds.map { sampleId ->
        val entry = checkNotNull(zip.getEntry("$sampleId.npy")) { "В NPZ нет $sampleId.npy" }
        val bytes = zip.getInputStream(entry).use { it.readBytes() }
        readNpyFloat32(bytes)
    }
}

private fun readNpyFloat32(bytes: ByteArray): FloatArray {
    check(bytes.size >= 10 && bytes.copyOfRange(0, 6).contentEquals(byteArrayOf(-109, 78, 85, 77, 80, 89))) {
        "Некорректная сигнатура NPY"
    }
    val majorVersion = bytes[6].toInt()
    val headerLengthBytes = if (majorVersion == 1) 2 else 4
    val headerLength = ByteBuffer.wrap(bytes, 8, headerLengthBytes)
        .order(ByteOrder.LITTLE_ENDIAN)
        .let { if (headerLengthBytes == 2) it.short.toInt() and 0xffff else it.int }
    val dataOffset = 8 + headerLengthBytes + headerLength
    val header = bytes.decodeToString(8 + headerLengthBytes, dataOffset)
    check("'<f4'" in header || "\"<f4\"" in header) { "Ожидался little-endian float32, получен $header" }
    check("(1, 3, 224, 224)" in header) { "Неожиданная форма NPY: $header" }
    val floats = (bytes.size - dataOffset) / Float.SIZE_BYTES
    check(floats == 3 * IMAGE_SIZE * IMAGE_SIZE) { "Неожиданный размер NPY: $floats float" }
    val buffer = ByteBuffer.wrap(bytes, dataOffset, bytes.size - dataOffset).order(ByteOrder.LITTLE_ENDIAN)
    return FloatArray(floats) { buffer.float }
}

private fun measurePreprocessing(
    imagesDirectory: File,
    references: List<Reference>,
    expectedInputs: List<FloatArray>
): PreprocessingMetrics {
    val durations = mutableListOf<Double>()
    val inputs = mutableListOf<FloatArray>()
    var maximumDifference = 0f
    references.forEachIndexed { index, reference ->
        val bitmap = checkNotNull(BitmapFactory.decodeFile(File(imagesDirectory, reference.imageFile).absolutePath)) {
            "Не удалось декодировать ${reference.imageFile}"
        }
        val started = SystemClock.elapsedRealtimeNanos()
        val actual = preprocess(bitmap)
        inputs += actual
        durations += (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0
        maximumDifference = maxOf(maximumDifference, maximumAbsoluteDifference(actual, expectedInputs[index]))
        bitmap.recycle()
    }
    return PreprocessingMetrics(
        meanMs = durations.average(),
        p50Ms = durations.percentile(0.50),
        p90Ms = durations.percentile(0.90),
        maxAbsDifference = maximumDifference,
        inputs = inputs
    )
}

private fun preprocess(source: Bitmap): FloatArray {
    val scale = IMAGE_SIZE.toDouble() / minOf(source.width, source.height)
    val resizedWidth = (source.width * scale).toInt()
    val resizedHeight = (source.height * scale).toInt()
    val resized = Bitmap.createScaledBitmap(source, resizedWidth, resizedHeight, true)
    val cropX = round((resizedWidth - IMAGE_SIZE) / 2.0).toInt()
    val cropY = round((resizedHeight - IMAGE_SIZE) / 2.0).toInt()
    val pixels = IntArray(IMAGE_SIZE * IMAGE_SIZE)
    resized.getPixels(pixels, 0, IMAGE_SIZE, cropX, cropY, IMAGE_SIZE, IMAGE_SIZE)

    val planeSize = IMAGE_SIZE * IMAGE_SIZE
    val input = FloatArray(3 * planeSize)
    pixels.forEachIndexed { index, pixel ->
        input[index] = ((pixel ushr 16) and 0xff) / 255f
        input[planeSize + index] = ((pixel ushr 8) and 0xff) / 255f
        input[2 * planeSize + index] = (pixel and 0xff) / 255f
    }
    if (resized !== source) resized.recycle()
    return input
}

private fun benchmarkModel(
    environment: OrtEnvironment,
    modelFile: File,
    inputs: List<FloatArray>,
    androidInputs: List<FloatArray>,
    references: List<Reference>,
    report: Report
): ModelMetrics {
    forceGc()
    val pssBefore = totalPssKb()
    val sessionStarted = SystemClock.elapsedRealtimeNanos()
    val session = environment.createSession(modelFile.absolutePath, OrtSession.SessionOptions())
    val sessionMs = (SystemClock.elapsedRealtimeNanos() - sessionStarted) / 1_000_000.0
    val pssAfterSession = totalPssKb()

    val firstStarted = SystemClock.elapsedRealtimeNanos()
    runInference(environment, session, inputs.first())
    val firstMs = (SystemClock.elapsedRealtimeNanos() - firstStarted) / 1_000_000.0

    val outputs = inputs.map { runInference(environment, session, it) }
    var referenceMaximumDifference = 0f
    var referenceTop1Matches = 0
    outputs.forEachIndexed { index, output ->
        referenceMaximumDifference = maxOf(
            referenceMaximumDifference,
            maximumAbsoluteDifference(output, references[index].probabilities)
        )
        if (output.argmax() == references[index].top1) referenceTop1Matches++
    }
    val androidOutputs = androidInputs.map { runInference(environment, session, it) }
    var androidMaximumDifference = 0f
    var androidTop1Matches = 0
    androidOutputs.forEachIndexed { index, output ->
        androidMaximumDifference = maxOf(
            androidMaximumDifference,
            maximumAbsoluteDifference(output, references[index].probabilities)
        )
        if (output.argmax() == references[index].top1) androidTop1Matches++
    }

    val warmDurations = DoubleArray(WARM_RUNS) {
        val started = SystemClock.elapsedRealtimeNanos()
        runInference(environment, session, inputs[it % inputs.size])
        (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0
    }.toList()
    val pssAfterInference = totalPssKb()
    session.close()

    report.line(
        "${modelFile.name}: bytes=${modelFile.length()}, session=${sessionMs.format(3)}ms, " +
            "first=${firstMs.format(3)}ms, warm_mean=${warmDurations.average().format(3)}ms, " +
            "warm_p50=${warmDurations.percentile(0.50).format(3)}ms, " +
            "warm_p90=${warmDurations.percentile(0.90).format(3)}ms"
    )
    report.line(
        "${modelFile.name}: pss_before=${pssBefore}KiB, pss_session=${pssAfterSession}KiB, " +
            "pss_after_inference=${pssAfterInference}KiB, " +
            "session_delta=${pssAfterSession - pssBefore}KiB, peak_delta=${pssAfterInference - pssBefore}KiB"
    )
    report.line(
        "${modelFile.name}: reference_top1=$referenceTop1Matches/${references.size}, " +
            "reference_max_abs_diff=${referenceMaximumDifference.format(8)}"
    )
    report.line(
        "${modelFile.name}: android_preprocess_top1=$androidTop1Matches/${references.size}, " +
            "android_preprocess_output_max_abs_diff=${androidMaximumDifference.format(8)}"
    )
    return ModelMetrics(outputs, referenceMaximumDifference, referenceTop1Matches)
}

private fun runInference(
    environment: OrtEnvironment,
    session: OrtSession,
    input: FloatArray
): FloatArray = OnnxTensor.createTensor(
    environment,
    FloatBuffer.wrap(input),
    longArrayOf(1, 3, IMAGE_SIZE.toLong(), IMAGE_SIZE.toLong())
).use { tensor ->
    session.run(mapOf("images" to tensor)).use { result ->
        @Suppress("UNCHECKED_CAST")
        (result[0].value as Array<FloatArray>)[0].copyOf()
    }
}

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private fun totalPssKb(): Int {
    val memoryInfo = Debug.MemoryInfo()
    Debug.getMemoryInfo(memoryInfo)
    return memoryInfo.totalPss
}

private fun forceGc() {
    repeat(2) {
        Runtime.getRuntime().gc()
        SystemClock.sleep(150)
    }
}

private fun maximumAbsoluteDifference(first: FloatArray, second: FloatArray): Float {
    assertEquals(first.size, second.size)
    var maximum = 0f
    for (index in first.indices) maximum = maxOf(maximum, kotlin.math.abs(first[index] - second[index]))
    return maximum
}

private fun FloatArray.argmax(): Int = indices.maxBy { this[it] }

private fun List<Double>.percentile(fraction: Double): Double {
    val sorted = sorted()
    return sorted[((sorted.lastIndex * fraction).roundToInt()).coerceIn(sorted.indices)]
}

private fun Number.format(digits: Int): String = String.format(Locale.US, "%.${digits}f", toDouble())

private class Report(private val file: File) {
    private val lines = mutableListOf<String>()

    fun line(value: String) {
        lines += value
        Log.i(TAG, value)
        println("[$TAG] $value")
        file.writeText(lines.joinToString(separator = "\n", postfix = "\n"))
    }

    fun finish() = line("completed=true")
}
