package link.agroculturescare.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class SiteAccessPairResponse(@SerialName("installation_id") val installationId: String,
    @SerialName("zone_id") val zoneId: String, @SerialName("site_id") val siteId: String, val credential: String) {
    override fun toString() = "SiteAccessPairResponse(<redacted>)"
}
