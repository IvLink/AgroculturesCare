package link.agroculturescare.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class SiteEventResponse(
    val id: String,
    @SerialName("zone_id") val zoneId: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("sensor_id") val sensorId: String,
    val metric: String?,
    val unit: String?,
    val rule: String,
    val state: String,
    @SerialName("started_at") val startedAt: String,
    @SerialName("activated_at") val activatedAt: String,
    @SerialName("recovered_at") val recoveredAt: String?,
    @SerialName("last_measured_at") val lastMeasuredAt: String,
    @SerialName("last_value") val lastValue: Double?,
    @SerialName("data_quality") val quality: String,
    val threshold: Double?,
    @SerialName("recovery_threshold") val recoveryThreshold: Double?,
    @SerialName("activation_seconds") val activationSeconds: Int,
    @SerialName("recovery_seconds") val recoverySeconds: Int,
)
