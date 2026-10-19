package link.agroculturescare.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class SiteReadingResponse(
    @SerialName("sensor_id") val sensorId: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("zone_id") val zoneId: String,
    val metric: String,
    val unit: String,
    val value: Double?,
    @SerialName("measured_at") val measuredAt: String?,
    val quality: String,
    val raw: Int? = null,
    @SerialName("dry_raw") val dryRaw: Int? = null,
    @SerialName("wet_raw") val wetRaw: Int? = null,
)
