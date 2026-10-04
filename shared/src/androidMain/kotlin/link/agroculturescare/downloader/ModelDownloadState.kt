package link.agroculturescare.downloader

sealed interface ModelDownloadState {
    data object Idle : ModelDownloadState
    data object CheckingManifest : ModelDownloadState
    data class Downloading(
        val fileName: String,
        val progress: Float,
        val downloaded: Long,
        val total: Long
    ) : ModelDownloadState
    data class Verifying(val fileName: String) : ModelDownloadState
    data class Error(val fileName: String, val message: String) : ModelDownloadState
    data object Complete : ModelDownloadState
}
