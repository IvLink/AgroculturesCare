package link.agroculturescare

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class CameraFocusOverlayTest {
    @Test
    fun centersSquareBetweenMeasuredButtonAndInput() {
        val frame = cameraFocusBounds(900f, 1600f, topInset = 100f, bottomInset = 300f)

        assertEquals(450f, frame.left + frame.side / 2f)
        assertEquals(700f, frame.top + frame.side / 2f)
        assertTrue(frame.top >= 100f)
        assertTrue(frame.top + frame.side <= 1300f)
    }

    @Test
    fun movesSquareAboveFeedbackWhenBottomBlockGrows() {
        val withoutFeedback = cameraFocusBounds(900f, 1600f, 100f, 300f)
        val withFeedback = cameraFocusBounds(900f, 1600f, 100f, 600f)

        assertTrue(withFeedback.top < withoutFeedback.top)
        assertEquals(550f, withFeedback.top + withFeedback.side / 2f)
        assertTrue(withFeedback.top + withFeedback.side <= 1000f)
    }
}
