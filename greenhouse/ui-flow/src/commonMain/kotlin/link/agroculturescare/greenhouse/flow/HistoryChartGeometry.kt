package link.agroculturescare.greenhouse.flow

/** Rendering geometry only: real elapsed time, never sample index spacing across gaps. */
internal object HistoryChartGeometry {
    fun fraction(timestamp: Long?, index: Int, count: Int, end: Long?, hours: Int): Float {
        if (timestamp == null || end == null) return index.toFloat() / (count - 1).coerceAtLeast(1)
        val span = hours * 60 * 60 * 1000L
        return ((timestamp - (end - span)).toDouble() / span).toFloat().coerceIn(0f, 1f)
    }
    fun adjacent(previous: Long?, next: Long?, bucketSeconds: Int): Boolean {
        if (previous == null || next == null) return true
        val bucket = bucketSeconds * 1000L
        return next >= previous && next / bucket - previous / bucket in 0..1
    }
}
