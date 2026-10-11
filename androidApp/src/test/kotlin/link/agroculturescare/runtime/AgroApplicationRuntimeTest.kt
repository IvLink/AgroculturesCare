package link.agroculturescare.runtime

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import link.agroculturescare.core.android.resources.ResourceOwner
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.koin.dsl.onClose
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.*

/** Never constructs AgroApplication or includes app/native-model/DB/config modules. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
internal class AgroApplicationRuntimeTest {
    @Test
    fun `when runtime starts then root owner is bound application context is normalized and factories stay lazy`() {
        stopKoin()
        val application: Application = RuntimeEnvironment.getApplication()
        val incoming = object : ContextWrapper(application) {}
        var creations = 0
        val components = module {
            factory { creations++; Any() }
        }
        val runtime = AgroApplicationRuntime(incoming, listOf(components))
        try {
            val graph = GlobalContext.get()
            assertSame(application, graph.get<Context>())
            val owner = graph.get<ResourceOwner>()
            assertSame(owner, graph.get<ResourceOwner>())
            assertEquals(0, creations)
            assertNotSame(graph.get<Any>(), graph.get<Any>())
            assertEquals(2, creations)
        } finally { runtime.close(); stopKoin() }
        assertNull(GlobalContext.getOrNull())
    }

    @Test
    fun `when runtime closes repeatedly then graph closes once before resources release in reverse order`() {
        stopKoin()
        val events = mutableListOf<String>()
        val components = module { single { Any() } onClose { events += "graph" } }
        val runtime = AgroApplicationRuntime(RuntimeEnvironment.getApplication(), listOf(components))
        try {
            val graph = GlobalContext.get()
            graph.get<Any>()
            val owner = graph.get<ResourceOwner>()
            owner.own(Any()) { assertNull(GlobalContext.getOrNull()); events += "first" }
            owner.own(Any()) { assertNull(GlobalContext.getOrNull()); events += "second" }
            runtime.close()
            runtime.close()
            assertEquals(listOf("graph", "second", "first"), events)
            assertNull(GlobalContext.getOrNull())
        } finally { runtime.close(); stopKoin() }
    }

    @Test
    fun `when resource release fails then graph is stopped remaining resources release and teardown stays terminal`() {
        stopKoin()
        val runtime = AgroApplicationRuntime(RuntimeEnvironment.getApplication(), emptyList())
        val events = mutableListOf<String>()
        val failure = IllegalArgumentException("owned release failed")
        try {
            val owner = GlobalContext.get().get<ResourceOwner>()
            owner.own(Any()) { events += "remaining" }
            owner.own(Any()) { events += "failing"; throw failure }
            assertSame(failure, assertFailsWith<IllegalArgumentException> { runtime.close() })
            assertEquals(listOf("failing", "remaining"), events)
            assertNull(GlobalContext.getOrNull())
            runtime.close()
            assertEquals(listOf("failing", "remaining"), events)
        } finally { runtime.close(); stopKoin() }
    }

    @Test
    fun `when graph shutdown callback fails then owned resources still release through finally`() {
        stopKoin()
        val events = mutableListOf<String>()
        val failure = IllegalStateException("graph close failed")
        var veto = true
        val components = module { single { Any() } onClose {
            events += "graph"
            if (veto) { veto = false; throw failure }
        } }
        val runtime = AgroApplicationRuntime(RuntimeEnvironment.getApplication(), listOf(components))
        try {
            val graph = GlobalContext.get()
            graph.get<Any>()
            graph.get<ResourceOwner>().own(Any()) { events += "resource" }
            assertSame(failure, assertFailsWith<IllegalStateException> { runtime.close() })
            assertEquals(listOf("graph", "resource"), events)
            runtime.close()
            assertEquals(listOf("graph", "resource"), events)
        } finally { runtime.close(); stopKoin() }
    }

    @Test
    fun `when startup eager factory fails then owned resource releases and no half started global graph remains`() {
        stopKoin()
        val releases = AtomicInteger()
        val failure = IllegalStateException("eager startup veto")
        val components = module {
            single<Any>(createdAtStart = true) {
                get<ResourceOwner>().own(Any()) { releases.incrementAndGet() }
                throw failure
            }
        }
        try {
            val caught = assertFails { AgroApplicationRuntime(RuntimeEnvironment.getApplication(), listOf(components)) }
            assertTrue(generateSequence(caught) { it.cause }.any { it === failure })
            assertEquals(1, releases.get())
            assertNull(GlobalContext.getOrNull(), "Failed startup must not leave a registered graph with a closed owner")
        } finally { stopKoin() }
    }

    @Test
    fun `when runtime is explicitly replaced then replacement gets independent owner and old owner stays closed`() {
        stopKoin()
        val first = AgroApplicationRuntime(RuntimeEnvironment.getApplication(), emptyList())
        val oldOwner = GlobalContext.get().get<ResourceOwner>()
        val releases = mutableListOf<String>()
        try { oldOwner.own(Any()) { releases += "old" } } finally { first.close() }
        val replacement = AgroApplicationRuntime(RuntimeEnvironment.getApplication(), emptyList())
        try {
            val newOwner = GlobalContext.get().get<ResourceOwner>()
            assertNotSame(oldOwner, newOwner)
            assertFailsWith<IllegalStateException> { oldOwner.own(Any()) { releases += "late-old" } }
            newOwner.own(Any()) { releases += "new" }
            first.close() // Closing the old runtime again must not stop the replacement graph.
            assertSame(newOwner, GlobalContext.get().get<ResourceOwner>())
            assertEquals(listOf("old", "late-old"), releases)
            replacement.close()
            assertEquals(listOf("old", "late-old", "new"), releases)
            assertNull(GlobalContext.getOrNull())
        } finally { replacement.close(); stopKoin() }
    }

    @Test
    fun `when another runtime startup rejects existing global graph then first runtime and owner remain usable`() {
        stopKoin()
        val first = AgroApplicationRuntime(RuntimeEnvironment.getApplication(), emptyList())
        val graph = GlobalContext.get()
        val owner = graph.get<ResourceOwner>()
        val releases = mutableListOf<String>()
        try {
            owner.own(Any()) { releases += "before" }
            assertFails { AgroApplicationRuntime(RuntimeEnvironment.getApplication(), emptyList()) }
            assertSame(graph, GlobalContext.getOrNull(), "Startup rollback must not tear down an unrelated running graph")
            assertSame(owner, graph.get<ResourceOwner>())
            owner.own(Any()) { releases += "after" }
            assertEquals(emptyList(), releases)
            first.close()
            assertEquals(listOf("after", "before"), releases)
            assertNull(GlobalContext.getOrNull())
        } finally { first.close(); stopKoin() }
    }

    @Test
    fun `when concurrent callers close runtime then graph and resource release exactly once`() {
        stopKoin()
        val graphCloses = AtomicInteger()
        val releases = AtomicInteger()
        val components = module { single { Any() } onClose { graphCloses.incrementAndGet() } }
        val runtime = AgroApplicationRuntime(RuntimeEnvironment.getApplication(), listOf(components))
        GlobalContext.get().get<Any>()
        GlobalContext.get().get<ResourceOwner>().own(Any()) { releases.incrementAndGet() }
        val executor = Executors.newFixedThreadPool(4)
        val ready = CountDownLatch(4)
        val start = CountDownLatch(1)
        try {
            val futures = List(4) {
                executor.submit {
                    ready.countDown()
                    check(start.await(5, TimeUnit.SECONDS))
                    runtime.close()
                }
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            start.countDown()
            futures.forEach { it.get(5, TimeUnit.SECONDS) }
            assertEquals(1, graphCloses.get())
            assertEquals(1, releases.get())
            assertNull(GlobalContext.getOrNull())
        } finally {
            start.countDown()
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
            runtime.close()
            stopKoin()
        }
    }
}
