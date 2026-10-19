package link.agroculturescare.greenhouse.model

/** Empty base URL explicitly selects the in-app demo; connection failures never select it. */
data class SiteApiConfig(val baseUrl: String = "", val zoneId: String = "zone-1",
    val source: MeasurementOrigin = MeasurementOrigin.SIMULATOR, val boardId: String = "") {
    init {
        require(source != MeasurementOrigin.DEMO)
        require(!isConfigured || source == MeasurementOrigin.SIMULATOR || boardId.matches(Regex("(?:[0-9a-f]{2}){8,16}")))
    }
    val isConfigured: Boolean get() = baseUrl.isNotBlank()
    val cacheKey: String get() = "${source.name}:${baseUrl.trimEnd('/')}:$zoneId" +
        if (source == MeasurementOrigin.SIMULATOR) "" else ":$boardId"
    val storageScope: String get() = "${baseUrl.trimEnd('/')}|$zoneId" +
        if (source == MeasurementOrigin.SIMULATOR) "" else "|${source.name}|$boardId"
}
