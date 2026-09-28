package link.agroculturescare.scan

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.ImageProxy
import kotlin.math.round
import link.agroculturescare.scan.domain.LeafImage

internal class CameraLeafImage(
    private val imageProxy: ImageProxy,
    private val centerYFraction: Float = 0.5f
) : LeafImage {

    override fun centerCropArgb(size: Int): IntArray {
        require(size > 0) { "Размер изображения должен быть положительным." }
        val source = imageProxy.toBitmap()
        var upright: Bitmap? = null
        var resized: Bitmap? = null

        return try {
            val rotation = imageProxy.imageInfo.rotationDegrees
            val oriented = if (rotation == 0) {
                source
            } else {
                Bitmap.createBitmap(
                    source,
                    0,
                    0,
                    source.width,
                    source.height,
                    Matrix().apply { postRotate(rotation.toFloat()) },
                    true
                )
            }
            upright = oriented

            val (resizedWidth, resizedHeight) = scaledToShortestEdge(
                oriented.width, oriented.height, size
            )
            val scaled = Bitmap.createScaledBitmap(oriented, resizedWidth, resizedHeight, true)
            resized = scaled

            IntArray(size * size).also { pixels ->
                scaled.getPixels(
                    pixels,
                    0,
                    size,
                    round((resizedWidth - size) / 2.0).toInt(),
                    centeredCropTop(resizedHeight, size, centerYFraction),
                    size,
                    size
                )
            }
        } finally {
            resized?.takeIf { it !== upright && it !== source }?.recycle()
            upright?.takeIf { it !== source }?.recycle()
            source.recycle()
        }
    }
}

/** Погрешность Double не должна превращать короткую сторону 224 в 223 пикселя. */
internal fun scaledToShortestEdge(width: Int, height: Int, size: Int): Pair<Int, Int> {
    require(width > 0 && height > 0 && size > 0)
    val scale = size.toDouble() / minOf(width, height)
    return maxOf(size, (width * scale).toInt()) to maxOf(size, (height * scale).toInt())
}

internal fun centeredCropTop(imageHeight: Int, cropSize: Int, centerYFraction: Float): Int =
    round(imageHeight * centerYFraction.coerceIn(0f, 1f) - cropSize / 2.0)
        .toInt()
        .coerceIn(0, (imageHeight - cropSize).coerceAtLeast(0))
