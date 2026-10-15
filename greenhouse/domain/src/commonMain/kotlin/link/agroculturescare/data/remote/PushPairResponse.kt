package link.agroculturescare.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class PushPairResponse(@SerialName("installation_id") val installationId: String,
    @SerialName("zone_id") val zoneId: String, val credential: String, @SerialName("site_id") val siteId: String) {
    override fun toString() = "PushPairResponse(<redacted>)"
}
