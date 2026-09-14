package link.agroculturescare.di

import kotlin.coroutines.EmptyCoroutineContext
import link.agroculturescare.scan.AgroImageAnalyzer
import link.agroculturescare.scan.ScanAnalyzerFactory
import link.agroculturescare.scan.detector.OnnxLeafDetector
import link.agroculturescare.scan.domain.NoOpLeafDetector
import link.agroculturescare.scan.domain.exception.ScanExceptionsResolver
import link.agroculturescare.scan.domain.usecase.DetectLeafDiseaseUseCase
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val scanModule = module {
    single<ScanAnalyzerFactory> {
        val context = androidContext()
        ScanAnalyzerFactory { onUIEvent ->
            val detector = OnnxLeafDetector.fromFileOrNull(context) ?: NoOpLeafDetector
            AgroImageAnalyzer(
                detectLeafDisease = DetectLeafDiseaseUseCase(
                    detector = detector,
                    context = EmptyCoroutineContext,
                    resolver = ScanExceptionsResolver()
                ),
                onUIEvent = onUIEvent,
                closeDetector = { (detector as? AutoCloseable)?.close() }
            )
        }
    }
}
