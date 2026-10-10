package link.agroculturescare.scan

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream

internal fun encodeObservationThumbnail(pixels: IntArray, size: Int): ByteArray {
    val bitmap = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    return try {
        ByteArrayOutputStream().use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output))
            output.toByteArray()
        }
    } finally { bitmap.recycle() }
}
