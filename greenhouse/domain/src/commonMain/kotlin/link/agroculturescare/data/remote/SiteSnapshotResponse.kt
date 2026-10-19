package link.agroculturescare.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class SiteSnapshotResponse(
    @SerialName("schema_version") val schemaVersion: Int,
    val origin: String,
    val zone: SiteIdentityResponse,
    val device: SiteIdentityResponse,
    val scenario: String,
    @SerialName("generated_at") val generatedAt: String,
    val readings: List<SiteReadingResponse>,
    val history: List<SiteReadingResponse>,
    val events: List<SiteEventResponse> = emptyList(),
    @SerialName("history_hours") val historyHours: Int? = null,
    @SerialName("history_bucket_seconds") val historyBucketSeconds: Int? = null,
    val connection: String? = null,
    @SerialName("last_received_at") val lastReceivedAt: String? = null,
    @SerialName("timestamp_kind") val timestampKind: String? = null,
    @SerialName("events_configured") val eventsConfigured: Boolean = true,
)
