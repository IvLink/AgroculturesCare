package link.agroculturescare.scan.flow

sealed interface ScanEffect {
    data class DiagnoseDisease(val disease: String) : ScanEffect
}
