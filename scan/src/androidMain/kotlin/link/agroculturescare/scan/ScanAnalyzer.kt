package link.agroculturescare.scan

import androidx.camera.core.ImageAnalysis
import link.agroculturescare.scan.flow.ScanUIEvent

interface ScanAnalyzer : ImageAnalysis.Analyzer, AutoCloseable

fun interface ScanAnalyzerFactory {
    fun create(onUIEvent: (ScanUIEvent) -> Unit): ScanAnalyzer
}
