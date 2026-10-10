package link.agroculturescare.downloader

import io.ktor.client.engine.mock.respond
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
internal class ModelDownloadManagerTest {
    @get:Rule val temporary = TemporaryFolder()
    private val url = "https://models.example.test/manifest.json"

    @Test
    fun `when fetched manifest and installed digest match then check is complete and metadata is cached`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder()); f.writeTarget()
        f.withClient({ respond(f.json) }) { client ->
            val source = ModelManifestSource(client)
            val manager = ModelDownloadManager(f.directory, source, ModelDownloader(client))
            assertTrue(manager.check(url))
            assertEquals(ModelDownloadState.Complete, manager.state.value)
            assertEquals(f.manifest, source.decode(f.cache.readText()))
        }
    }

    @Test
    fun `when offline with valid cached manifest then only SHA verified files count as ready`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder()); f.cache.writeText(f.json); f.writeTarget()
        f.withClient({ throw IOException("offline") }) { client ->
            val manager = ModelDownloadManager(f.directory, ModelManifestSource(client), ModelDownloader(client))
            assertTrue(manager.check(url)); assertEquals(ModelDownloadState.Complete, manager.state.value)
            f.writeTarget(ByteArray(f.payload.size))
            assertFalse(manager.check(url)); assertEquals(ModelDownloadState.Idle, manager.state.value)
        }
    }

    @Test
    fun `when manifest cannot be fetched and no cache exists then installed filenames do not bypass startup gate`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder()); f.writeTarget()
        f.withClient({ throw IOException("offline") }) { client ->
            val manager = ModelDownloadManager(f.directory, ModelManifestSource(client), ModelDownloader(client))
            assertFalse(manager.check(url))
            assertIs<ModelDownloadState.Error>(manager.state.value)
            assertFalse(f.cache.exists())
        }
    }

    @Test
    fun `when cached metadata is invalid then offline check is false even with an installed model`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder()); f.writeTarget(); f.cache.writeText(f.json.replace("https://", "http://"))
        f.withClient({ throw IOException("offline") }) { client ->
            val manager = ModelDownloadManager(f.directory, ModelManifestSource(client), ModelDownloader(client))
            assertFalse(manager.check(url)); assertIs<ModelDownloadState.Error>(manager.state.value)
        }
    }

    @Test
    fun `when concurrent callers download missing files then mutex avoids duplicate manifest and model requests`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder())
        val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        val manifests = AtomicInteger(); val models = AtomicInteger()
        f.withClient({ request ->
            if (request.url.encodedPath.endsWith("manifest.json")) { manifests.incrementAndGet(); respond(f.json) }
            else { models.incrementAndGet(); entered.complete(Unit); release.await(); respond(f.payload) }
        }) { client ->
            val manager = ModelDownloadManager(f.directory, ModelManifestSource(client), ModelDownloader(client))
            val first = async { manager.downloadMissing(url) }
            awaitReal(entered)
            val second = async { manager.downloadMissing(url) }
            runCurrent()
            assertFalse(second.isCompleted)
            release.complete(Unit); first.await(); second.await()
            assertEquals(1, manifests.get()); assertEquals(1, models.get())
            assertEquals(ModelDownloadState.Complete, manager.state.value)
            assertContentEquals(f.payload, f.target.readBytes())
        }
    }

    @Test
    fun `when model download fails then manager is error not complete and old target is unchanged`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder()); val old = "old installation".toByteArray(); f.writeTarget(old)
        f.withClient({ request -> if (request.url.encodedPath.endsWith("manifest.json")) respond(f.json) else respond(ByteArray(f.payload.size)) }) { client ->
            val manager = ModelDownloadManager(f.directory, ModelManifestSource(client), ModelDownloader(client))
            manager.downloadMissing(url)
            assertIs<ModelDownloadState.Error>(manager.state.value)
            assertContentEquals(old, f.target.readBytes())
            assertFalse(f.part.exists())
        }
    }

    @Test
    fun `when check is cancelled then cancellation escapes instead of returning false`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder()); val entered = CompletableDeferred<Unit>()
        f.withClient({ entered.complete(Unit); CompletableDeferred<Unit>().await(); error("unreachable") }) { client ->
            val manager = ModelDownloadManager(f.directory, ModelManifestSource(client), ModelDownloader(client))
            val call = async { manager.check(url) }
            awaitReal(entered); call.cancelAndJoin()
            assertTrue(call.isCancelled); assertEquals(ModelDownloadState.Idle, manager.state.value)
            assertFalse(f.cache.exists())
        }
    }

    @Test
    fun `when download is cancelled then mutex is released and retry can install`() = runTest {
        val f = ModelDownloadTestFixture(temporary.newFolder()); val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        var blockDownload = true
        f.withClient({ request ->
            if (request.url.encodedPath.endsWith("manifest.json")) respond(f.json)
            else { if (blockDownload) { entered.complete(Unit); release.await() }; respond(f.payload) }
        }) { client ->
            val manager = ModelDownloadManager(f.directory, ModelManifestSource(client), ModelDownloader(client))
            val call = async { manager.downloadMissing(url) }
            awaitReal(entered); call.cancelAndJoin()
            assertTrue(call.isCancelled); assertEquals(ModelDownloadState.Idle, manager.state.value)
            assertFalse(f.target.exists())
            blockDownload = false; manager.downloadMissing(url)
            assertEquals(ModelDownloadState.Complete, manager.state.value)
            assertContentEquals(f.payload, f.target.readBytes())
        }
    }

    private suspend fun awaitReal(signal: CompletableDeferred<Unit>) = withContext(Dispatchers.Default) { withTimeout(5_000) { signal.await() } }
}
