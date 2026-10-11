package link.agroculturescare.permissions

/** Installed before ActivityScenario launch and removed after scenario closure. */
internal object PermissionIntegrationTestSession {
    @Volatile var state: PermissionIntegrationState? = null
}
