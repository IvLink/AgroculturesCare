package link.agroculturescare.greenhouse.flow

interface GreenhousePushDelegate {
    fun onStatusRefresh()
    fun onCodeChanged(code: String)
    fun onBeginPermissionRequest(): Boolean
    fun onPermissionResult(granted: Boolean)
    fun onDisable()
}
