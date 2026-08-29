package link.agroculturescare

sealed interface AgroUiState {
    data object Idle : AgroUiState
    data object Scanning : AgroUiState
    data class ProcessingRAG(val diseaseName: String) : AgroUiState
    data class GeneratingAnswer(val context: String) : AgroUiState
    data class FinalVerdict(
        val title: String,
        val answer: String,
        val sources: String
    ) : AgroUiState
}
