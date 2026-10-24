package link.agroculturescare.downloader

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.readAvailable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** Streams to .part, verifies exact size/SHA-256, then replaces the installed file. */
class ModelDownloader(private val client: HttpClient) {
    suspend fun download(
        baseUrl: String,
        manifestFile: ModelFile,
        targetDir: File,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> },
    ) = withContext(Dispatchers.IO) {
        val target = manifestFile.resolveTarget(targetDir)
        val part = File(target.parentFile, "${target.name}.part")
        target.parentFile?.mkdirs()
        if (part.exists() && part.length() == manifestFile.size &&
            sha256(part).equals(manifestFile.sha256, ignoreCase = true)) {
            coroutineContext.ensureActive()
            install(part, target)
            onProgress(manifestFile.size, manifestFile.size)
            return@withContext
        }
        val startByte = if (part.exists() && part.length() < manifestFile.size) part.length() else 0L
        val digest = MessageDigest.getInstance("SHA-256")
        // Hash large prefixes before opening HTTP: do not leave a response stream idle while hashing GBs.
        if (startByte > 0) digestPrefix(part, startByte, digest)
        client.prepareGet("${baseUrl.trimEnd('/')}/${manifestFile.key}") {
            if (startByte > 0) header(HttpHeaders.Range, "bytes=$startByte-")
        }.execute { response ->
            val offset = when (response.status) {
                HttpStatusCode.OK -> {
                    digest.reset() // Server ignored Range: restart, do not append or retain the prefix hash.
                    0L
                }
                HttpStatusCode.PartialContent -> {
                    val range = response.headers[HttpHeaders.ContentRange]
                    val match = range?.let { CONTENT_RANGE.matchEntire(it) }
                    val start = match?.groupValues?.get(1)?.toLongOrNull()
                    val end = match?.groupValues?.get(2)?.toLongOrNull()
                    val total = match?.groupValues?.get(3)?.toLongOrNull()
                    if (start != startByte || total != manifestFile.size || end != manifestFile.size - 1) {
                        throw IOException("Invalid Content-Range for ${manifestFile.key}")
                    }
                    startByte
                }
                else -> throw IOException("HTTP ${response.status.value} downloading ${manifestFile.key}")
            }
            RandomAccessFile(part, "rw").use { output ->
                if (offset == 0L) output.setLength(0L)
                val buffer = ByteArray(BUFFER_SIZE)
                output.seek(offset)
                var downloaded = offset
                val channel = response.bodyAsChannel()
                onProgress(downloaded, manifestFile.size)
                while (true) {
                    coroutineContext.ensureActive()
                    val count = channel.readAvailable(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    if (downloaded + count > manifestFile.size) throw IOException("Model exceeds manifest size")
                    output.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                    downloaded += count
                    onProgress(downloaded, manifestFile.size)
                }
                if (downloaded != manifestFile.size) throw IOException("Incomplete model download")
                output.fd.sync()
            }
        }
        coroutineContext.ensureActive()
        val actual = digest.digest().toHex()
        if (!actual.equals(manifestFile.sha256, ignoreCase = true)) {
            part.delete()
            throw IOException("SHA-256 mismatch for ${manifestFile.key}")
        }
        install(part, target)
    }

    private suspend fun digestPrefix(part: File, size: Long, digest: MessageDigest) {
        part.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            var remaining = size
            while (remaining > 0) {
                coroutineContext.ensureActive()
                val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (count <= 0) throw IOException("Incomplete resume prefix")
                digest.update(buffer, 0, count)
                remaining -= count
            }
        }
    }

    private fun install(part: File, target: File) {
        try {
            Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        private const val BUFFER_SIZE = 256 * 1024
        private val CONTENT_RANGE = Regex("bytes (\\d+)-(\\d+)/(\\d+)")

        suspend fun isPresent(targetDir: File, manifestFile: ModelFile): Boolean {
            val file = manifestFile.resolveTarget(targetDir)
            return file.isFile && file.length() == manifestFile.size &&
                sha256(file).equals(manifestFile.sha256, ignoreCase = true)
        }

        private suspend fun sha256(file: File): String = file.inputStream().use { sha256(it) }

        internal suspend fun sha256(input: java.io.InputStream): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                coroutineContext.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
            return digest.digest().toHex()
        }

        private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
    }
}
