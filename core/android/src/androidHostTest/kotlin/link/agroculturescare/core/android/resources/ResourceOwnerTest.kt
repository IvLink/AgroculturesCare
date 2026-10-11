package link.agroculturescare.core.android.resources

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class ResourceOwnerTest {
    @Test
    fun `when arbitrary resource is owned then it is returned unchanged and released synchronously`() {
        val owner = ResourceOwner()
        val resource = Any() // No AutoCloseable contract is required.
        val releases = mutableListOf<Any>()
        val caller = Thread.currentThread()
        var releaseThread: Thread? = null

        assertSame(resource, owner.own(resource) {
            releases += it
            releaseThread = Thread.currentThread()
        })
        assertEquals(emptyList(), releases)
        owner.close()

        assertEquals(listOf(resource), releases)
        assertSame(caller, releaseThread)
    }

    @Test
    fun `when equal but distinct resources and duplicate identity are owned then first callbacks run in reverse order`() {
        val owner = ResourceOwner()
        val first = EqualResource("same")
        val second = EqualResource("same")
        val third = EqualResource("third")
        val releases = mutableListOf<String>()
        assertEquals(first, second)

        owner.own(first) { assertSame(first, it); releases += "first" }
        owner.own(second) { assertSame(second, it); releases += "second" }
        owner.own(third) { assertSame(third, it); releases += "third" }
        assertSame(first, owner.own(first) { releases += "duplicate" })
        owner.close()
        owner.close()

        assertEquals(listOf("third", "second", "first"), releases)
    }

    @Test
    fun `when several releases fail then all resources release and later failures are suppressed in release order`() {
        val owner = ResourceOwner()
        val firstFailure = AssertionError("last registered")
        val secondFailure = IllegalArgumentException("middle registered")
        val thirdFailure = IllegalStateException("first registered")
        val releases = mutableListOf<String>()
        owner.own(Any()) { releases += "first"; throw thirdFailure }
        owner.own(Any()) { releases += "successful" }
        owner.own(Any()) { releases += "middle"; throw secondFailure }
        owner.own(Any()) { releases += "last"; throw firstFailure }

        val thrown = assertFailsWith<AssertionError> { owner.close() }

        assertSame(firstFailure, thrown)
        assertEquals(listOf(secondFailure, thirdFailure), thrown.suppressed.toList())
        assertEquals(listOf("last", "middle", "successful", "first"), releases)
        owner.close() // A failed close is still terminal, not a retry of failed releases.
        assertEquals(listOf("last", "middle", "successful", "first"), releases)
    }

    @Test
    fun `when two callbacks throw the same failure instance then remaining resources still release`() {
        val owner = ResourceOwner()
        val sharedFailure = IllegalStateException("shared release failure")
        val releases = mutableListOf<String>()
        owner.own(Any()) { releases += "remaining" }
        owner.own(Any()) { releases += "second"; throw sharedFailure }
        owner.own(Any()) { releases += "first"; throw sharedFailure }

        val thrown = assertFailsWith<IllegalStateException> { owner.close() }

        assertSame(sharedFailure, thrown)
        assertEquals(listOf("first", "second", "remaining"), releases)
        assertTrue(thrown.suppressed.none { it === thrown }, "Never attempt self-suppression")
    }

    @Test
    fun `when registration follows empty close then resource releases before registration rejects`() {
        val owner = ResourceOwner()
        val resource = Any()
        val releases = mutableListOf<Any>()
        owner.close()
        owner.close()

        assertFailsWith<IllegalStateException> { owner.own(resource) { releases += it } }

        assertEquals(listOf(resource), releases)
        owner.close()
        assertEquals(listOf(resource), releases)
    }

    @Test
    fun `when late registration release fails then rejection retains release failure as suppressed`() {
        val owner = ResourceOwner()
        val releaseFailure = AssertionError("late cleanup failed")
        val releases = AtomicInteger()
        owner.close()

        val rejection = assertFailsWith<IllegalStateException> {
            owner.own(Any()) { releases.incrementAndGet(); throw releaseFailure }
        }

        assertEquals(listOf(releaseFailure), rejection.suppressed.toList())
        assertEquals(1, releases.get())
        owner.close()
        assertEquals(1, releases.get())
    }

    @Test
    fun `when close failed then late registration still releases and rejects instead of reopening owner`() {
        val owner = ResourceOwner()
        val releaseFailure = IllegalArgumentException("original cleanup failed")
        val releases = mutableListOf<String>()
        owner.own(Any()) { releases += "original"; throw releaseFailure }
        assertSame(releaseFailure, assertFailsWith<IllegalArgumentException> { owner.close() })

        assertFailsWith<IllegalStateException> {
            owner.own(Any()) { releases += "late" }
        }
        owner.close()

        assertEquals(listOf("original", "late"), releases)
    }

    @Test
    fun `when concurrent registrations share identity then exactly one release is retained`() {
        val owner = ResourceOwner()
        val resource = Any()
        val releases = AtomicInteger()
        try {
            runConcurrently(List(8) {
                { assertSame(resource, owner.own(resource) { releases.incrementAndGet() }) }
            })
            assertEquals(0, releases.get())
            owner.close()
            assertEquals(1, releases.get())
        } finally {
            owner.close()
        }
    }

    @Test
    fun `when distinct registrations race with closing then every resource releases exactly once`() {
        // Both permitted linearizations are valid: accepted then drained, or released and rejected.
        repeat(20) {
            val owner = ResourceOwner()
            val resources = List(8) { Any() }
            val releases = List(8) { AtomicInteger() }
            val registrations: List<() -> Unit> = resources.mapIndexed { index, resource ->
                {
                    try {
                        assertSame(resource, owner.own(resource) { releases[index].incrementAndGet() })
                    } catch (rejected: IllegalStateException) {
                        assertEquals(1, releases[index].get(), "Rejected resource must release before throwing")
                        assertTrue(rejected.suppressed.isEmpty())
                    }
                }
            }
            try {
                runConcurrently(registrations + listOf<() -> Unit>({ owner.close() }))
                owner.close()
                assertEquals(List(8) { 1 }, releases.map { it.get() })
            } finally {
                owner.close()
            }
        }
    }

    @Test
    fun `when several callers close concurrently then each resource releases only once`() {
        val owner = ResourceOwner()
        val releases = List(5) { AtomicInteger() }
        releases.forEach { count -> owner.own(Any()) { count.incrementAndGet() } }
        try {
            runConcurrently(List(8) { { owner.close() } })
            assertEquals(List(5) { 1 }, releases.map { it.get() })
        } finally {
            owner.close()
        }
    }

    @Test
    fun `when close callback is blocked then late registration releases without waiting for callback lock`() {
        val owner = ResourceOwner()
        val releaseStarted = CountDownLatch(1)
        val allowRelease = CountDownLatch(1)
        val releaseFinished = AtomicInteger()
        val lateReleases = AtomicInteger()
        val executor = Executors.newFixedThreadPool(2)
        owner.own(Any()) {
            releaseStarted.countDown()
            await(allowRelease)
            releaseFinished.incrementAndGet()
        }
        try {
            val closing = executor.submit { owner.close() }
            await(releaseStarted)
            assertEquals(0, releaseFinished.get())
            assertTrue(!closing.isDone, "The initiating close must wait for its callback")

            val registering = executor.submit {
                assertFailsWith<IllegalStateException> {
                    owner.own(Any()) { lateReleases.incrementAndGet() }
                }
                assertEquals(1, lateReleases.get())
            }
            registering.get(10, TimeUnit.SECONDS)
            assertEquals(0, releaseFinished.get())
            allowRelease.countDown()
            closing.get(10, TimeUnit.SECONDS)
            assertEquals(1, releaseFinished.get())
            assertEquals(1, lateReleases.get())
        } finally {
            allowRelease.countDown()
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS))
            owner.close()
        }
    }

    @Test
    fun `when release reenters owner then late resource releases and remaining callbacks still run`() {
        val owner = ResourceOwner()
        val releases = mutableListOf<String>()
        owner.own(Any()) { releases += "remaining" }
        owner.own(Any()) {
            releases += "reentrant"
            owner.close()
            assertFailsWith<IllegalStateException> {
                owner.own(Any()) { releases += "late" }
            }
        }

        owner.close()

        assertEquals(listOf("reentrant", "late", "remaining"), releases)
    }

    private fun runConcurrently(actions: List<() -> Unit>) {
        val ready = CountDownLatch(actions.size)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(actions.size)
        try {
            val futures = actions.map { action ->
                executor.submit {
                    ready.countDown()
                    await(start)
                    action()
                }
            }
            await(ready)
            start.countDown()
            futures.forEach { it.get(10, TimeUnit.SECONDS) }
        } finally {
            start.countDown()
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS))
        }
    }

    private fun await(latch: CountDownLatch) {
        assertTrue(latch.await(10, TimeUnit.SECONDS), "Timed out waiting for coordinated test worker")
    }

    private data class EqualResource(val value: String)
}
