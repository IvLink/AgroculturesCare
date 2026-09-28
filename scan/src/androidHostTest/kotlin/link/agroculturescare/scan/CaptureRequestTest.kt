package link.agroculturescare.scan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class CaptureRequestTest {
    @Test
    fun whenRequestedThenExactlyOneFrameCanClaimInference() {
        val capture = CaptureRequest()
        assertNull(capture.claim())
        assertTrue(capture.request(0.38f))
        assertFalse(capture.request())
        assertEquals(0.38f, capture.claim())
        assertNull(capture.claim())
        assertFalse(capture.request())
        capture.finish()
        assertNull(capture.claim())
        assertTrue(capture.request())
    }

    @Test
    fun whenPreviewStopsThenPendingCaptureIsCancelled() {
        val capture = CaptureRequest()
        assertTrue(capture.request())
        capture.cancel()
        assertNull(capture.claim())
        assertTrue(capture.request())
        capture.close()
        assertNull(capture.claim())
        assertFalse(capture.request())
    }

    @Test
    fun whenClosedDuringInferenceThenRequestCannotRearm() {
        val capture = CaptureRequest()
        assertTrue(capture.request())
        assertEquals(0.5f, capture.claim())
        capture.close()
        capture.finish()
        assertFalse(capture.request())
    }

    @Test
    fun frameCropUsesTheCapturedPreviewCenterForBothInputSizes() {
        val center = 0.4f
        assertEquals(432, centeredCropTop(1280, 160, center))
        assertEquals(400, centeredCropTop(1280, 224, center))
        assertEquals(0, centeredCropTop(1280, 160, 0f))
        assertEquals(1120, centeredCropTop(1280, 160, 1f))
    }

    @Test
    fun shortestEdgeNeverFallsBelowModelInputBecauseOfFloatingPointRounding() {
        for (width in 1..600 step 13) {
            for (height in 1..600 step 17) {
                for (size in listOf(160, 224)) {
                    val (resizedWidth, resizedHeight) = scaledToShortestEdge(width, height, size)
                    assertEquals(size, minOf(resizedWidth, resizedHeight))
                }
            }
        }
        assertEquals(224, scaledToShortestEdge(393, 516, 224).first)
    }
}
