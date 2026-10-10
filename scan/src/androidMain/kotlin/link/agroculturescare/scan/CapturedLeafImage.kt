package link.agroculturescare.scan

import link.agroculturescare.scan.domain.LeafImage

/** Reuses exactly the crop arrays consumed by ONNX while the source ImageProxy is alive. */
internal class CapturedLeafImage(private val source: LeafImage) : LeafImage {
    private val crops = mutableMapOf<Int, IntArray>()
    override fun centerCropArgb(size: Int): IntArray = crops.getOrPut(size) { source.centerCropArgb(size) }
}
