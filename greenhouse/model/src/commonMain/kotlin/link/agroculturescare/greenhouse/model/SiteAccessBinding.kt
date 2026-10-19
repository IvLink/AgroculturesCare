package link.agroculturescare.greenhouse.model

data class SiteAccessBinding(val installationId: String, val zoneId: String, val siteId: String, val credential: String) {
    override fun toString() = "SiteAccessBinding(installationId=$installationId, zoneId=$zoneId, siteId=$siteId, credential=<redacted>)"
}
