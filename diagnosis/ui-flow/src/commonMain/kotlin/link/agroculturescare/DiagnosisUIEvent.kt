package link.agroculturescare

sealed interface DiagnosisUIEvent {
    data class OnDiagnose(val disease: String) : DiagnosisUIEvent
    data object OnFindProducts : DiagnosisUIEvent
    data object OnShowDoseForm : DiagnosisUIEvent
    data class OnCalculate(
        val area: String,
        val areaUnit: String,
        val rate: String,
        val doseUnit: String
    ) : DiagnosisUIEvent
    data object OnReset : DiagnosisUIEvent
    object OnRetry : DiagnosisUIEvent
    object OnDismissError : DiagnosisUIEvent
}
