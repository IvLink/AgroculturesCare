package link.agroculturescare.greenhouse.flow

import kotlin.test.*

internal class HistoryChartGeometryTest {
    private val end = 1_800_000_000_000L
    private val hour = 3_600_000L
    @Test
    fun `when weekly points have a six day gap then x reflects elapsed time not sample count`() {
        assertEquals(0f, HistoryChartGeometry.fraction(end-168*hour,0,3,end,168))
        assertEquals(1f/7f, HistoryChartGeometry.fraction(end-144*hour,1,3,end,168))
        assertEquals(1f, HistoryChartGeometry.fraction(end,2,3,end,168))
        assertEquals(0.75f, HistoryChartGeometry.fraction(end-6*hour,0,2,end,24))
    }
    @Test
    fun `when buckets are missing reversed or null then segments respect real bucket adjacency`() {
        val bucket = 1_800_000L
        val base = end / bucket * bucket
        assertTrue(HistoryChartGeometry.adjacent(base,base+bucket-1,1800))
        assertTrue(HistoryChartGeometry.adjacent(base,base+2*bucket-1,1800))
        assertFalse(HistoryChartGeometry.adjacent(base,base+2*bucket,1800))
        assertFalse(HistoryChartGeometry.adjacent(base,base-1,1800))
        assertFalse(HistoryChartGeometry.adjacent(base,base+600_000,300))
    }
}
