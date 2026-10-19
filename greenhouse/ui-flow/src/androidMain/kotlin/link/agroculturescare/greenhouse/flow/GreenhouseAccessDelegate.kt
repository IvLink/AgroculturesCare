package link.agroculturescare.greenhouse.flow

interface GreenhouseAccessDelegate {
    fun onStatusRefresh()
    fun onCodeChanged(code: String)
    fun onPair()
}
