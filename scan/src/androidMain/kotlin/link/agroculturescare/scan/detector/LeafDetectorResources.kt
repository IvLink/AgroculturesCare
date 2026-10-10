package link.agroculturescare.scan.detector

import link.agroculturescare.scan.domain.LeafDetector

class LeafDetectorResources internal constructor(
    val detector: LeafDetector,
    private val closeResources: () -> Unit,
) : AutoCloseable {
    override fun close() = closeResources()
}
