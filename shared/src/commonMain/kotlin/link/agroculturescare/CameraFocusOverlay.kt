package link.agroculturescare

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

internal data class CameraFocusBounds(val left: Float, val top: Float, val side: Float)

/** Центр свободной зоны между кнопкой камеры и ручным вводом, включая блок статуса. */
internal fun cameraFocusBounds(
    width: Float,
    height: Float,
    topInset: Float,
    bottomInset: Float
): CameraFocusBounds {
    val freeTop = topInset.coerceIn(0f, height)
    val freeBottom = (height - bottomInset).coerceIn(freeTop, height)
    val side = minOf(width * 0.88f, (freeBottom - freeTop) * 0.88f)
    return CameraFocusBounds(
        left = (width - side) / 2f,
        top = (freeTop + freeBottom - side) / 2f,
        side = side
    )
}

@Composable
internal fun CameraFocusOverlay(frame: CameraFocusBounds, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        if (frame.side < 1f) return@Canvas

        val shade = Color.Black.copy(alpha = 0.35f)
        val frameBottom = frame.top + frame.side
        drawRect(shade, size = Size(size.width, frame.top))
        drawRect(shade, topLeft = Offset(0f, frameBottom),
            size = Size(size.width, size.height - frameBottom))
        drawRect(shade, topLeft = Offset(0f, frame.top), size = Size(frame.left, frame.side))
        drawRect(shade, topLeft = Offset(frame.left + frame.side, frame.top),
            size = Size(size.width - frame.left - frame.side, frame.side))
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(frame.left, frame.top),
            size = Size(frame.side, frame.side),
            cornerRadius = CornerRadius(12.dp.toPx()),
            style = Stroke(width = 3.dp.toPx())
        )
    }
}
