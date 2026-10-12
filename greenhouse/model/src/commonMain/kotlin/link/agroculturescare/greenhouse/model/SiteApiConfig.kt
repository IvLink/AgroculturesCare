package link.agroculturescare.greenhouse.model

/** Empty base URL explicitly selects the in-app demo; connection failures never select it. */
data class SiteApiConfig(val baseUrl: String = "", val zoneId: String = "zone-1") {
    val isConfigured: Boolean get() = baseUrl.isNotBlank()
}
