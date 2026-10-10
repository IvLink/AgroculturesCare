package link.agroculturescare.scan

import link.agroculturescare.scan.domain.LeafImage
import org.junit.Test
import kotlin.test.*

internal class CapturedLeafImageTest {
    @Test
    fun repeatedSizeReturnsTheExactOriginalCropWithoutReadingTheFrameAgain() {
        val requests = mutableListOf<Int>()
        val original = IntArray(160 * 160) { 0xff123456.toInt() + it }
        val captured = CapturedLeafImage(LeafImage { size ->
            requests += size
            if (requests.size > 1) error("Frame already released or changed")
            original
        })
        val consumedByGate = captured.centerCropArgb(160)
        val consumedByThumbnail = captured.centerCropArgb(160)
        assertSame(original, consumedByGate)
        assertSame(consumedByGate, consumedByThumbnail)
        assertContentEquals(original, consumedByThumbnail)
        assertEquals(listOf(160), requests)
    }

    @Test
    fun gateAndClassifierSizesHaveIndependentCachesWithTheirActualPixels() {
        val gate = IntArray(160 * 160) { 0xffcc2211.toInt() }
        val classifier = IntArray(224 * 224) { 0xff1133ee.toInt() }
        val requests = mutableListOf<Int>()
        val captured = CapturedLeafImage(LeafImage { size ->
            requests += size
            when (size) { 160 -> gate; 224 -> classifier; else -> error("Unexpected crop size") }
        })
        assertSame(gate, captured.centerCropArgb(160))
        assertSame(classifier, captured.centerCropArgb(224))
        assertSame(classifier, captured.centerCropArgb(224))
        assertSame(gate, captured.centerCropArgb(160))
        assertEquals(listOf(160, 224), requests)
        assertNotSame(gate, classifier)
    }

    @Test
    fun separateCapturesNeverReuseAnotherFramesCrop() {
        var calls = 0
        val source = LeafImage { size -> IntArray(size * size) { ++calls } }
        val first = CapturedLeafImage(source).centerCropArgb(2)
        val second = CapturedLeafImage(source).centerCropArgb(2)
        assertContentEquals(intArrayOf(1, 2, 3, 4), first)
        assertContentEquals(intArrayOf(5, 6, 7, 8), second)
        assertNotSame(first, second)
    }
}
