package link.agroculturescare.scan.detector

import java.io.File
import java.security.MessageDigest

internal fun File.modelIdentity(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().buffered().use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return "$name:sha256:" + digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
