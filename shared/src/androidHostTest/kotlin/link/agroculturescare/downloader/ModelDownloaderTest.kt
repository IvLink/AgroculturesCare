package link.agroculturescare.downloader

import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

internal class ModelDownloaderTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun `when hashing stream then exact SHA256 is preserved`() = runTest {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            "abc".byteInputStream().use { ModelDownloader.sha256(it) })
    }

    @Test
    fun `when hash is cancelled after a chunk then next read never runs and caller closes stream`() = runTest {
        var reads = 0
        var closed = false
        val hashing = launch(start = CoroutineStart.UNDISPATCHED) {
            val operation = coroutineContext
            val input = object : java.io.InputStream() {
                override fun read(): Int = error("Unexpected single-byte read")
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    reads++
                    check(reads == 1) { "Hash continued reading after cancellation" }
                    buffer[offset] = 42
                    operation.cancel()
                    return 1
                }
                override fun close() { closed = true }
            }
            input.use { ModelDownloader.sha256(it) }
        }
        hashing.join()
        assertTrue(hashing.isCancelled)
        assertEquals(1, reads)
        assertTrue(closed)
        assertTrue(coroutineContext.isActive)
    }

    @Test
    fun `when full model downloads then exact bytes hash progress and nested installation are verified`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder())
        val progress = mutableListOf<Pair<Long, Long>>()
        f.withClient({ request ->
            assertEquals("https://models.example.test/assets/nested/model.bin", request.url.toString())
            assertNull(request.headers["Range"])
            respond(f.payload)
        }) { client ->
            ModelDownloader(client).download(f.manifest.base_url + "/", f.file, f.directory) { count, size -> progress += count to size }
            assertContentEquals(f.payload, f.target.readBytes())
            assertTrue(ModelDownloader.isPresent(f.directory, f.file))
            assertFalse(f.part.exists())
            assertEquals(0L to f.file.size, progress.first())
            assertEquals(f.file.size to f.file.size, progress.last())
            assertTrue(progress.zipWithNext().all { (a, b) -> a.first <= b.first })
            assertTrue(progress.all { it.second == f.file.size && it.first in 0..f.file.size })
        }
    }

    @Test
    fun `when partial file exists and server honors Range206 then prefix is hashed and appended exactly once`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder()); f.writePart(f.payload.copyOfRange(0, 5))
        f.withClient({ request ->
            assertEquals("bytes=5-", request.headers["Range"])
            respond(f.payload.copyOfRange(5, f.payload.size), HttpStatusCode.PartialContent, headersOf("Content-Range", "bytes 5-${f.file.size - 1}/${f.file.size}"))
        }) { client ->
            ModelDownloader(client).download(f.manifest.base_url, f.file, f.directory)
            assertContentEquals(f.payload, f.target.readBytes()); assertFalse(f.part.exists())
        }
    }

    @Test
    fun `when Range is ignored with truncated200 then old prefix is reset and new partial can resume`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder()); f.writePart("bad".toByteArray())
        var calls = 0
        f.withClient({ request ->
            calls++
            if (calls == 1) {
                assertEquals("bytes=3-", request.headers["Range"])
                respond(f.payload.copyOfRange(0, 7), HttpStatusCode.OK)
            } else {
                assertEquals("bytes=7-", request.headers["Range"])
                respond(f.payload.copyOfRange(7, f.payload.size), HttpStatusCode.PartialContent, headersOf("Content-Range", "bytes 7-${f.file.size - 1}/${f.file.size}"))
            }
        }) { client ->
            val downloader = ModelDownloader(client)
            assertFailsWith<IOException> { downloader.download(f.manifest.base_url, f.file, f.directory) }
            assertFalse(f.target.exists()); assertContentEquals(f.payload.copyOfRange(0, 7), f.part.readBytes())
            downloader.download(f.manifest.base_url, f.file, f.directory)
            assertContentEquals(f.payload, f.target.readBytes()); assertEquals(2, calls)
        }
    }

    @Test
    fun `when Range is ignored with full200 then model restarts rather than appending`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder()); f.writePart("bad".toByteArray())
        f.withClient({ respond(f.payload) }) { client ->
            ModelDownloader(client).download(f.manifest.base_url, f.file, f.directory)
            assertContentEquals(f.payload, f.target.readBytes()); assertFalse(f.part.exists())
        }
    }

    @Test
    fun `when ContentRange has wrong start end total or syntax then installed target and prefix remain unchanged`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder()); val old = "installed-before-failure".toByteArray(); f.writeTarget(old)
        val prefix = f.payload.copyOfRange(0, 5)
        listOf("bytes 4-${f.file.size - 1}/${f.file.size}", "bytes 5-${f.file.size - 2}/${f.file.size}", "bytes 5-${f.file.size - 1}/${f.file.size + 1}", "garbage").forEach { range ->
            f.writePart(prefix)
            f.withClient({ respond(f.payload, HttpStatusCode.PartialContent, headersOf("Content-Range", range)) }) { client ->
                assertFailsWith<IOException> { ModelDownloader(client).download(f.manifest.base_url, f.file, f.directory) }
                assertContentEquals(old, f.target.readBytes()); assertContentEquals(prefix, f.part.readBytes())
            }
        }
    }

    @Test
    fun `when model has exact size but wrong hash then partial is deleted and existing target survives`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder()); val old = "previous-good-install".toByteArray(); f.writeTarget(old)
        f.withClient({ respond(ByteArray(f.payload.size) { 65 }) }) { client ->
            assertFailsWith<IOException> { ModelDownloader(client).download(f.manifest.base_url, f.file, f.directory) }
            assertFalse(f.part.exists()); assertContentEquals(old, f.target.readBytes())
        }
    }

    @Test
    fun `when model exceeds declared size then target is not overwritten`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder()); f.writeTarget()
        f.withClient({ respond(f.payload + byteArrayOf(1)) }) { client ->
            assertFailsWith<IOException> { ModelDownloader(client).download(f.manifest.base_url, f.file, f.directory) }
            assertContentEquals(f.payload, f.target.readBytes())
        }
    }

    @Test
    fun `when complete verified part exists then it installs without making a request`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder()); f.writePart(f.payload)
        var calls = 0
        f.withClient({ calls++; error("Must install locally") }) { client ->
            ModelDownloader(client).download(f.manifest.base_url, f.file, f.directory)
            assertEquals(0, calls); assertContentEquals(f.payload, f.target.readBytes()); assertFalse(f.part.exists())
        }
    }

    @Test
    fun `when installed file has same length but wrong digest then isPresent rejects it`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder()); f.writeTarget(ByteArray(f.payload.size))
        assertFalse(ModelDownloader.isPresent(f.directory, f.file))
        f.writeTarget(); assertTrue(ModelDownloader.isPresent(f.directory, f.file.copy(sha256 = f.file.sha256.uppercase())))
    }

    @Test
    fun `when HTTP fails or request is cancelled then original installation and resumable prefix survive`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder()); f.writeTarget(); f.writePart(f.payload.copyOfRange(0, 5))
        f.withClient({ respond("unavailable", HttpStatusCode.ServiceUnavailable) }) { client ->
            assertFailsWith<IOException> { ModelDownloader(client).download(f.manifest.base_url, f.file, f.directory) }
        }
        f.withClient({ throw CancellationException("test cancellation") }) { client ->
            assertIs<CancellationException>(runCatching { ModelDownloader(client).download(f.manifest.base_url, f.file, f.directory) }.exceptionOrNull())
        }
        assertContentEquals(f.payload, f.target.readBytes()); assertContentEquals(f.payload.copyOfRange(0, 5), f.part.readBytes())
    }
}
