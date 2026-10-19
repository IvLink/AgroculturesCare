package link.agroculturescare.mapper

import link.agroculturescare.data.remote.SiteAccessPairResponse
import link.agroculturescare.greenhouse.model.SiteAccessBinding

internal fun SiteAccessPairResponse.toDomain(installation: String, zone: String): SiteAccessBinding {
    require(installationId == installation && zoneId == zone)
    require(siteId.matches(Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")))
    require(credential.matches(Regex("[A-Za-z0-9_-]{40,128}")))
    return SiteAccessBinding(installationId, zoneId, siteId, credential)
}
