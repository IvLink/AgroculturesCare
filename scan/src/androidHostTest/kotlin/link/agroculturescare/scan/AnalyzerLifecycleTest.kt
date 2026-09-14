package link.agroculturescare.scan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class AnalyzerLifecycleTest {
    @Test
    fun closeDuringAnalysisDefersResourceCloseUntilAnalysisEnds() {
        var closeCalls = 0
        val lifecycle = AnalyzerLifecycle { closeCalls++ }

        assertTrue(lifecycle.beginAnalysis())
        lifecycle.close()
        assertEquals(0, closeCalls)

        lifecycle.endAnalysis()

        assertEquals(1, closeCalls)
        assertFalse(lifecycle.beginAnalysis())
    }

    @Test
    fun repeatedCloseClosesResourceExactlyOnce() {
        var closeCalls = 0
        val lifecycle = AnalyzerLifecycle { closeCalls++ }

        lifecycle.close()
        lifecycle.close()

        assertEquals(1, closeCalls)
        assertFalse(lifecycle.beginAnalysis())
    }
}
