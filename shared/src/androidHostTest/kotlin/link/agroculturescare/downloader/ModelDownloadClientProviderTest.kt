package link.agroculturescare.downloader

import android.app.Application
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIOEngineConfig
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.plugin
import io.ktor.client.request.get
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import link.agroculturescare.core.android.resources.ResourceOwner
import link.agroculturescare.downloader.di.modelDownloadModule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
internal class ModelDownloadClientProviderTest {
    @Test
    fun `when owner closes then actual CIO client and engine jobs complete exactly once`() {
        val owner = ResourceOwner()
        val client = ModelDownloadClientProvider(owner).create()
        val clientJob = assertNotNull(client.coroutineContext[Job])
        val engineJob = assertNotNull(client.engine.coroutineContext[Job])
        val completions = AtomicInteger()
        clientJob.invokeOnCompletion { completions.incrementAndGet() }
        try {
            assertIs<CIOEngineConfig>(client.engine.config)
            assertTrue(clientJob.isActive)
            assertTrue(engineJob.isActive)
            owner.close()
            awaitClosed(client)
            owner.close()
            assertTrue(clientJob.isCompleted)
            assertTrue(engineJob.isCompleted)
            assertEquals(1, completions.get())
        } finally { owner.close() }
    }

    @Test
    fun `when provider creates two clients then each identity is independently owned and closed`() {
        val owner = ResourceOwner()
        val provider = ModelDownloadClientProvider(owner)
        val first = provider.create()
        val second = provider.create()
        try {
            assertNotSame(first, second)
            assertNotSame(first.engine, second.engine)
            assertTrue(assertNotNull(first.coroutineContext[Job]).isActive)
            assertTrue(assertNotNull(second.coroutineContext[Job]).isActive)
            owner.close()
            awaitClosed(first)
            awaitClosed(second)
        } finally { owner.close() }
    }

    @Test
    fun `when request pipeline prepares offline request then configured connect and socket timeouts are unchanged`() = runBlocking {
        val owner = ResourceOwner()
        val client = ModelDownloadClientProvider(owner).create()
        var timeout: HttpTimeoutConfig? = null
        var intercepted = 0
        // Stop in HttpSend after HttpTimeout applies defaults, BEFORE any CIO engine/DNS/socket call.
        client.plugin(HttpSend).intercept { request ->
            intercepted++
            timeout = request.getCapabilityOrNull(HttpTimeoutCapability)
            throw OfflineRequestStopped()
        }
        try {
            assertFailsWith<OfflineRequestStopped> { client.get("https://offline.invalid/never-sent") }
            assertEquals(1, intercepted)
            val configured = assertNotNull(timeout)
            assertEquals(15_000L, configured.connectTimeoutMillis)
            assertEquals(30_000L, configured.socketTimeoutMillis)
            assertNull(configured.requestTimeoutMillis, "Streaming model downloads must not acquire a total request timeout")
        } finally {
            owner.close()
            awaitClosed(client)
        }
    }

    @Test
    fun `when production module resolves then client is lazy shared and not closed by Koin shutdown`() {
        val owner = ResourceOwner()
        var ownerResolutions = 0
        val graph = koinApplication {
            androidContext(RuntimeEnvironment.getApplication())
            modules(module { single { ownerResolutions++; owner } }, modelDownloadModule)
        }
        try {
            assertEquals(0, ownerResolutions)
            graph.koin.get<ModelDownloader>()
            val client = graph.koin.get<HttpClient>(named<ModelManifestSource>())
            assertSame(client, graph.koin.get<HttpClient>(named<ModelManifestSource>()))
            val source = graph.koin.get<ModelManifestSource>()
            assertSame(source, graph.koin.get<ModelManifestSource>())
            assertEquals(1, ownerResolutions)
            assertIs<CIOEngineConfig>(client.engine.config)
            val clientJob = assertNotNull(client.coroutineContext[Job])
            assertTrue(clientJob.isActive)
            graph.close()
            assertTrue(clientJob.isActive, "Feature DI has no resource onClose policy")
            owner.close()
            awaitClosed(client)
        } finally {
            try { graph.close() } finally { owner.close() }
        }
    }

    private fun awaitClosed(client: HttpClient) = runBlocking {
        withTimeout(5_000) {
            assertNotNull(client.coroutineContext[Job]).join()
            assertNotNull(client.engine.coroutineContext[Job]).join()
        }
    }

    private class OfflineRequestStopped : IllegalStateException("QA intercepted request before network engine")
}
