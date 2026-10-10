package link.agroculturescare.scan.detector

import java.security.MessageDigest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

internal class ModelIdentityTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun identityContainsFilenameAndExactSha256OfActualFileBytes() {
        val file = temporary.newFile("classifier.onnx").apply { writeBytes(byteArrayOf(97, 98, 99)) }
        assertEquals("classifier.onnx:sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", file.modelIdentity())
        file.writeBytes(byteArrayOf(97, 98, 99, 100))
        assertEquals("classifier.onnx:sha256:88d4266fd4e6338d13b845fcf289579d209c897823b9217da3e161936f031589", file.modelIdentity())
    }

    @Test
    fun digestIncludesAllChunksAndThePartialFinalChunk() {
        val bytes = ByteArray(20_003) { (it % 251).toByte() }
        val file = temporary.newFile("gate.onnx").apply { writeBytes(bytes) }
        val expectedDigest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
        assertEquals("gate.onnx:sha256:$expectedDigest", file.modelIdentity())
    }

    @Test
    fun emptyFileUsesStandardEmptyDigestRatherThanUnknownModelIdentity() {
        val file = temporary.newFile("empty.onnx")
        assertEquals("empty.onnx:sha256:e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", file.modelIdentity())
    }
}
