package link.agroculturescare.downloader

import io.ktor.http.URLProtocol
import io.ktor.http.Url
import java.io.File

internal fun ModelManifest.validate() {
    require(version > 0 && files.isNotEmpty()) { "Invalid model manifest" }
    val base = Url(base_url)
    require(base.protocol == URLProtocol.HTTPS && base.host.isNotBlank()) { "Model base URL must use HTTPS" }
    require(files.map { it.key }.distinct().size == files.size) { "Duplicate model paths" }
    files.forEach { it.validate() }
}

internal fun ModelFile.validate() {
    require(key.matches(Regex("[A-Za-z0-9._/-]+")) && !key.startsWith('/') &&
        key.split('/').none { it.isEmpty() || it == "." || it == ".." }) { "Invalid model path" }
    require(size > 0 && sha256.matches(Regex("[a-fA-F0-9]{64}"))) { "Invalid model integrity metadata" }
}

internal fun ModelFile.resolveTarget(directory: File): File {
    validate()
    val root = directory.canonicalFile
    return File(root, key).canonicalFile.also {
        require(it.toPath().startsWith(root.toPath())) { "Model path is outside target directory" }
    }
}
