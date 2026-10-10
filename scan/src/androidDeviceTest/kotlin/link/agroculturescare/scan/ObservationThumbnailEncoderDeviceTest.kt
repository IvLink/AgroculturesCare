package link.agroculturescare.scan

import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import link.agroculturescare.scan.domain.LeafImage
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.*

/** Pure synthetic crops only: no camera, ONNX session, model downloads, or Gemma. */
@RunWith(AndroidJUnit4::class)
class ObservationThumbnailEncoderDeviceTest {
    @Test
    fun thumbnailUsesActualCachedClassifierPixelsAndIsAValidJpegAtClassifierSize() {
        val requests = mutableListOf<Int>()
        val gatePixels = IntArray(160 * 160) { Color.RED }
        val classifierPixels = IntArray(224 * 224) { Color.BLUE }
        val captured = CapturedLeafImage(LeafImage { size ->
            requests += size
            when (size) { 160 -> gatePixels; 224 -> classifierPixels; else -> error("Wrong crop size") }
        })
        assertSame(gatePixels, captured.centerCropArgb(160))
        val inferencePixels = captured.centerCropArgb(224)
        assertSame(classifierPixels, inferencePixels)
        val bytes = encodeObservationThumbnail(captured.centerCropArgb(224), 224)
        assertEquals(listOf(160, 224), requests)
        assertEquals(0xff, bytes[0].toInt() and 255)
        assertEquals(0xd8, bytes[1].toInt() and 255)
        val bitmap = assertNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        try {
            assertEquals(224, bitmap.width)
            assertEquals(224, bitmap.height)
            val center = bitmap.getPixel(112, 112)
            assertTrue(Color.blue(center) > 240 && Color.red(center) < 15 && Color.green(center) < 15,
                "Classifier thumbnail must contain the actual blue classifier crop, not the red gate crop")
        } finally { bitmap.recycle() }
    }

    @Test
    fun rejectedCaptureThumbnailUsesItsGateCropWithoutRequestingClassifierPixels() {
        var crops = 0
        val captured = CapturedLeafImage(LeafImage { size ->
            assertEquals(160, size)
            crops++
            IntArray(size * size) { Color.GREEN }
        })
        captured.centerCropArgb(160) // Consumed by the rejecting gate.
        val bytes = encodeObservationThumbnail(captured.centerCropArgb(160), 160)
        assertEquals(1, crops)
        val bitmap = assertNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        try {
            assertEquals(160, bitmap.width)
            assertEquals(160, bitmap.height)
            val center = bitmap.getPixel(80, 80)
            assertTrue(Color.green(center) > 240 && Color.red(center) < 15 && Color.blue(center) < 15)
        } finally { bitmap.recycle() }
    }
}
