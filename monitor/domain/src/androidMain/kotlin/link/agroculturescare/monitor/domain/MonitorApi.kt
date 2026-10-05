package link.agroculturescare.monitor.domain

import link.agroculturescare.monitor.model.Detection

/**
 * API client for the Raspberry Pi monitoring system.
 * Implementations: real HTTP client or mock for testing/offline.
 */
interface MonitorApi {
    suspend fun getDetections(limit: Int = 20): List<Detection>
    suspend fun getDetection(id: String): Detection?
}
