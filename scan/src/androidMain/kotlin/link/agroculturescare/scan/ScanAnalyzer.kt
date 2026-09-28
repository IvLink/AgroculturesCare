package link.agroculturescare.scan

import androidx.camera.core.ImageAnalysis
import link.agroculturescare.scan.flow.ScanUIEvent

interface ScanAnalyzer : ImageAnalysis.Analyzer, AutoCloseable {
    /** Запрашивает обработку только следующего доступного кадра. */
    fun requestCapture(centerYFraction: Float): Boolean
    fun cancelCapture()
}

fun interface ScanAnalyzerFactory {
    fun create(onUIEvent: (ScanUIEvent) -> Unit): ScanAnalyzer
}
