package link.agroculturescare

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

data class CameraFocusBounds(val left: Float, val top: Float, val side: Float)

/** Центр свободной зоны между кнопкой камеры и ручным вводом, включая блок статуса. */
fun cameraFocusBounds(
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
fun CameraFocusOverlay(frame: CameraFocusBounds, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        if (frame.side < 1f) return@Canvas

        val radius = CornerRadius(12.dp.toPx())
        val shade = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(Offset.Zero, size))
            addRoundRect(RoundRect(
                Rect(frame.left, frame.top, frame.left + frame.side, frame.top + frame.side), radius,
            ))
        }
        drawPath(shade, Color.Black.copy(alpha = 0.48f))
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(frame.left, frame.top),
            size = Size(frame.side, frame.side),
            cornerRadius = radius,
            style = Stroke(width = 3.dp.toPx())
        )
    }
}
