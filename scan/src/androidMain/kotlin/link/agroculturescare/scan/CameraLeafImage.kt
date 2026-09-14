package link.agroculturescare.scan

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.ImageProxy
import kotlin.math.round
import link.agroculturescare.scan.domain.LeafImage

internal class CameraLeafImage(
    private val imageProxy: ImageProxy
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

            val scale = size.toDouble() / minOf(oriented.width, oriented.height)
            val resizedWidth = (oriented.width * scale).toInt()
            val resizedHeight = (oriented.height * scale).toInt()
            val scaled = Bitmap.createScaledBitmap(oriented, resizedWidth, resizedHeight, true)
            resized = scaled

            IntArray(size * size).also { pixels ->
                scaled.getPixels(
                    pixels,
                    0,
                    size,
                    round((resizedWidth - size) / 2.0).toInt(),
                    round((resizedHeight - size) / 2.0).toInt(),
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
