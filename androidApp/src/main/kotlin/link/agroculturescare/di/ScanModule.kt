package link.agroculturescare.di

import android.content.Context
import android.util.Log
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.EmptyCoroutineContext
import link.agroculturescare.BuildConfig
import link.agroculturescare.scan.AgroImageAnalyzer
import link.agroculturescare.scan.ScanAnalyzerFactory
import link.agroculturescare.scan.flow.di.scanUiFlowModule
import link.agroculturescare.scan.detector.OnnxLeafDetector
import link.agroculturescare.scan.detector.OnnxTomatoLeafGate
import link.agroculturescare.scan.detector.TOMATO_MODEL_DIRECTORY
import link.agroculturescare.scan.detector.createLeafDetectorResources
import link.agroculturescare.scan.domain.exception.ScanExceptionsResolver
import link.agroculturescare.scan.domain.usecase.DetectLeafDiseaseUseCase
import link.agroculturescare.history.model.HistoryUseCases
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val scanModule = module {
    includes(scanUiFlowModule)
    single<ScanAnalyzerFactory> {
        val context = androidContext()
        ScanAnalyzerFactory { onUIEvent ->
            // Модели и хэш gate загружаются лишь на первом запрошенном кадре, на CameraX IO executor.
            val resources = lazy {
                val gate = OnnxTomatoLeafGate.fromFileOrNull(context)
                val classifier = loadClassifier(context)
                createLeafDetectorResources(
                    gate = gate,
                    classifier = classifier,
                    closeGate = { gate?.close() },
                    closeClassifier = { classifier?.close() }
                )
            }
            AgroImageAnalyzer(
                detectLeafDisease = {
                    DetectLeafDiseaseUseCase(
                        detector = resources.value.detector,
                        context = EmptyCoroutineContext,
                        resolver = ScanExceptionsResolver()
                    )
                },
                onUIEvent = onUIEvent,
                closeDetector = { if (resources.isInitialized()) resources.value.close() },
                snapshotDirectory = if (BuildConfig.DEBUG) context.cacheDir else null,
                recordObservation = { get<HistoryUseCases>().save },
                modelId = { resources.value.detector.modelId },
            )
        }
    }
}

private const val PILOT_DIRECTORY = "$TOMATO_MODEL_DIRECTORY/phone_pilot"
private const val PILOT_FILE = "tomato9_phone_pilot_int8_qdq.onnx"
private const val PILOT_SHA256 = "da504e0d0415445adeee3bd4356d93a329b9db2b8680cfd9d47f96135eb64719"
private const val TAG = "ScanModule"

private fun loadClassifier(context: Context): OnnxLeafDetector? {
    if (BuildConfig.DEBUG) {
        val pilot = File(File(context.filesDir, PILOT_DIRECTORY), PILOT_FILE)
        if (pilot.isFile) {
            return runCatching {
                check(pilot.sha256() == PILOT_SHA256) { "Неверный SHA-256 пилотного classifier" }
                OnnxLeafDetector.fromFile(context, PILOT_DIRECTORY, PILOT_FILE)
            }.onSuccess {
                Log.i(TAG, "Загружен отдельный INT8-пилот: $PILOT_FILE")
            }.onFailure {
                Log.e(TAG, "Пилотная модель недоступна; распознавание по камере отключено", it)
            }.getOrNull()
        }
    }
    return OnnxLeafDetector.fromFileOrNull(context)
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
