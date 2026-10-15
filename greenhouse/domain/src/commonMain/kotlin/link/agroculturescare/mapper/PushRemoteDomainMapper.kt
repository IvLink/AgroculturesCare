package link.agroculturescare.mapper

import link.agroculturescare.data.remote.PushPairResponse
import link.agroculturescare.greenhouse.model.PushBinding

internal fun PushPairResponse.toDomain(installation: String, zone: String): PushBinding {
    require(installationId == installation && zoneId == zone && credential.matches(Regex("[A-Za-z0-9_-]{40,128}")))
    require(siteId.matches(Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")))
    return PushBinding(installationId, zoneId, credential, enabled = true, siteId = siteId)
}
