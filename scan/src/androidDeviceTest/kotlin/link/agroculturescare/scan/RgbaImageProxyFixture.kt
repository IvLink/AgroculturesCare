package link.agroculturescare.scan

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.media.Image
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageInfo
import androidx.camera.core.ImageProxy
import androidx.camera.core.impl.TagBundle
import androidx.camera.core.impl.utils.ExifData
import java.nio.ByteBuffer

/** Uses CameraX's inherited toBitmap(), not a test-provided bitmap or mocked crop conversion. */
internal class RgbaImageProxyFixture : ImageProxy {
    private val frameWidth = 224
    private val frameHeight = 448
    private val rgba = ByteBuffer.allocateDirect(frameWidth * frameHeight * 4)
    private var crop = Rect(0, 0, frameWidth, frameHeight)
    var closeCalls = 0
        private set
    var bufferReads = 0
        private set

    init {
        for (y in 0 until frameHeight) for (x in 0 until frameWidth) {
            val color = when {
                y < frameHeight / 2 && x < frameWidth / 2 -> Color.RED
                y < frameHeight / 2 -> Color.YELLOW
                x < frameWidth / 2 -> Color.GREEN
                else -> Color.BLUE
            }
            putColor(color)
        }
        rgba.rewind()
    }

    private val plane = object : ImageProxy.PlaneProxy {
        override fun getRowStride() = frameWidth * 4
        override fun getPixelStride() = 4
        override fun getBuffer(): ByteBuffer {
            check(closeCalls == 0) { "Production tried reading a closed frame" }
            bufferReads++
            return rgba.duplicate().apply { rewind() }
        }
    }
    private val info = object : ImageInfo {
        override fun getTagBundle(): TagBundle = TagBundle.emptyBundle()
        override fun getTimestamp() = 123_456_789L
        override fun getRotationDegrees() = 0
        override fun populateExifData(exifBuilder: ExifData.Builder) = Unit
    }

    override fun getFormat() = PixelFormat.RGBA_8888
    override fun getWidth() = frameWidth
    override fun getHeight() = frameHeight
    override fun getPlanes(): Array<ImageProxy.PlaneProxy> = arrayOf(plane)
    override fun getImageInfo(): ImageInfo = info
    override fun getCropRect(): Rect = Rect(crop)
    override fun setCropRect(rect: Rect?) { crop = rect?.let(::Rect) ?: Rect(0, 0, frameWidth, frameHeight) }
    @ExperimentalGetImage
    override fun getImage(): Image? = null
    override fun close() { closeCalls++ }

    /** A second conversion after inference would now see magenta, proving crop-cache reuse. */
    fun replacePixelsAfterInference() {
        check(closeCalls == 0)
        rgba.rewind()
        repeat(frameWidth * frameHeight) { putColor(Color.MAGENTA) }
        rgba.rewind()
    }

    private fun putColor(color: Int) {
        rgba.put(Color.red(color).toByte())
        rgba.put(Color.green(color).toByte())
        rgba.put(Color.blue(color).toByte())
        rgba.put(Color.alpha(color).toByte())
    }
}
