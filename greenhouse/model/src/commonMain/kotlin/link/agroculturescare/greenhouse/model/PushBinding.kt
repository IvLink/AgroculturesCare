package link.agroculturescare.greenhouse.model

data class PushBinding(val installationId: String, val zoneId: String, val credential: String,
    val enabled: Boolean, val syncPending: Boolean = false, val siteId: String = "") {
    override fun toString() = "PushBinding(installationId=$installationId, zoneId=$zoneId, credential=<redacted>, enabled=$enabled, syncPending=$syncPending)"
}
