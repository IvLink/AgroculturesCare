package link.agroculturescare.scan

internal class AnalyzerLifecycle(
    private val closeResource: () -> Unit
) {
    private val lock = Any()
    private var activeAnalyses = 0
    private var closeRequested = false
    private var resourceClosed = false

    fun beginAnalysis(): Boolean = synchronized(lock) {
        if (closeRequested) return@synchronized false
        activeAnalyses++
        true
    }

    fun endAnalysis() {
        val shouldClose = synchronized(lock) {
            check(activeAnalyses > 0) { "Нет активного анализа для завершения." }
            activeAnalyses--
            markClosedIfIdle()
        }
        if (shouldClose) closeResource()
    }

    fun close() {
        val shouldClose = synchronized(lock) {
            closeRequested = true
            markClosedIfIdle()
        }
        if (shouldClose) closeResource()
    }

    private fun markClosedIfIdle(): Boolean {
        if (!closeRequested || activeAnalyses != 0 || resourceClosed) return false
        resourceClosed = true
        return true
    }
}
