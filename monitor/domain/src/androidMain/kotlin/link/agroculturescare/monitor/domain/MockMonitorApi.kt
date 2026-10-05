package link.agroculturescare.monitor.domain

import link.agroculturescare.monitor.model.Detection
import link.agroculturescare.monitor.model.DetectionBox

/**
 * Mock API for testing and development without a real Pi.
 * Returns realistic detection data.
 */
class MockMonitorApi : MonitorApi {

    override suspend fun getDetections(limit: Int): List<Detection> {
        return mockDetections.take(limit)
    }

    override suspend fun getDetection(id: String): Detection? {
        return mockDetections.find { it.id == id }
    }

    private companion object {
        val mockDetections = listOf(
            Detection(
                id = "det-001",
                timestamp = System.currentTimeMillis() - 300_000,
                imageUrl = "https://pub-468f832052384377b93fc61afac2c978.r2.dev/detections/det-001.jpg",
                boxes = listOf(
                    DetectionBox(x = 0.32f, y = 0.28f, width = 0.18f, height = 0.22f, className = "late_blight", confidence = 0.87f),
                    DetectionBox(x = 0.61f, y = 0.45f, width = 0.15f, height = 0.19f, className = "healthy", confidence = 0.94f)
                ),
                plantId = 17
            ),
            Detection(
                id = "det-002",
                timestamp = System.currentTimeMillis() - 900_000,
                imageUrl = "https://pub-468f832052384377b93fc61afac2c978.r2.dev/detections/det-002.jpg",
                boxes = listOf(
                    DetectionBox(x = 0.45f, y = 0.32f, width = 0.20f, height = 0.25f, className = "early_blight", confidence = 0.72f)
                ),
                plantId = 8
            ),
            Detection(
                id = "det-003",
                timestamp = System.currentTimeMillis() - 1_800_000,
                imageUrl = "https://pub-468f832052384377b93fc61afac2c978.r2.dev/detections/det-003.jpg",
                boxes = listOf(
                    DetectionBox(x = 0.20f, y = 0.35f, width = 0.16f, height = 0.20f, className = "healthy", confidence = 0.91f),
                    DetectionBox(x = 0.55f, y = 0.28f, width = 0.17f, height = 0.21f, className = "healthy", confidence = 0.88f),
                    DetectionBox(x = 0.78f, y = 0.42f, width = 0.14f, height = 0.18f, className = "leaf_mold", confidence = 0.65f)
                ),
                plantId = 23
            ),
            Detection(
                id = "det-004",
                timestamp = System.currentTimeMillis() - 3_600_000,
                imageUrl = "https://pub-468f832052384377b93fc61afac2c978.r2.dev/detections/det-004.jpg",
                boxes = listOf(
                    DetectionBox(x = 0.40f, y = 0.30f, width = 0.22f, height = 0.28f, className = "late_blight", confidence = 0.93f)
                ),
                plantId = 31
            ),
            Detection(
                id = "det-005",
                timestamp = System.currentTimeMillis() - 7_200_000,
                imageUrl = "https://pub-468f832052384377b93fc61afac2c978.r2.dev/detections/det-005.jpg",
                boxes = listOf(
                    DetectionBox(x = 0.28f, y = 0.25f, width = 0.19f, height = 0.24f, className = "septoria_leaf_spot", confidence = 0.78f),
                    DetectionBox(x = 0.62f, y = 0.38f, width = 0.16f, height = 0.20f, className = "healthy", confidence = 0.96f)
                ),
                plantId = 4
            )
        )
    }
}
