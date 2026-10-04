package link.agroculturescare.downloader

import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Downloads a single model file from R2 with resume, SHA-256 verification, and atomic install.
 *
 * Flow: download to `.part` → verify SHA-256 → rename to final name.
 * Resume: if `.part` exists, continues from its current size using HTTP Range.
 */
object ModelDownloader {

    private const val BUFFER_SIZE = 256 * 1024

    fun isPresent(targetDir: File, manifestFile: ModelFile): Boolean {
        val file = File(targetDir, manifestFile.key)
        if (!file.exists() || file.length() != manifestFile.size) return false
        return sha256(file) == manifestFile.sha256
    }

    suspend fun download(
        baseUrl: String,
        manifestFile: ModelFile,
        targetDir: File,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> }
    ) {
        val target = File(targetDir, manifestFile.key)
        val part = File(targetDir, "${manifestFile.key}.part")
        target.parentFile?.mkdirs()

        // Resume from .part if it exists and is smaller than the expected size
        val startByte = if (part.exists() && part.length() < manifestFile.size) part.length() else 0L

        val connection = URL("$baseUrl/${manifestFile.key}").openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.connectTimeout = 30_000
        connection.readTimeout = 30_000
        if (startByte > 0) {
            connection.setRequestProperty("Range", "bytes=$startByte-")
        }
        connection.connect()

        val responseCode = connection.responseCode
        if (responseCode != 200 && responseCode != 206) {
            connection.disconnect()
            throw RuntimeException("HTTP $responseCode downloading ${manifestFile.key}")
        }

        val digest = MessageDigest.getInstance("SHA-256")
        RandomAccessFile(part, "rw").use { raf ->
            raf.seek(startByte)
            // If resuming, hash the existing prefix
            if (startByte > 0) {
                raf.seek(0)
                val buf = ByteArray(BUFFER_SIZE)
                var remaining = startByte
                while (remaining > 0) {
                    val read = raf.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                    if (read < 0) break
                    digest.update(buf, 0, read)
                    remaining -= read
                }
                raf.seek(startByte)
            }

            val buffer = ByteArray(BUFFER_SIZE)
            var downloaded = startByte
            connection.inputStream.use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    raf.write(buffer, 0, read)
                    digest.update(buffer, 0, read)
                    downloaded += read
                    onProgress(downloaded, manifestFile.size)
                }
            }
        }
        connection.disconnect()

        // Verify SHA-256
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != manifestFile.sha256) {
            part.delete()
            throw RuntimeException("SHA-256 mismatch for ${manifestFile.key}: expected ${manifestFile.sha256.take(16)}..., got ${actual.take(16)}...")
        }

        // Atomic install
        if (target.exists()) target.delete()
        if (!part.renameTo(target)) {
            part.copyTo(target, overwrite = true)
            part.delete()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
