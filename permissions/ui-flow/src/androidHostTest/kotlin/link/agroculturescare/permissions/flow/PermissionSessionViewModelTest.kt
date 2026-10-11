package link.agroculturescare.permissions.flow

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import link.agroculturescare.permissions.model.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
internal class PermissionSessionViewModelTest {
    private val session by lazy { PermissionSessionViewModel() }
    private val denied = PermissionResult(PermissionStatus.DENIED)
    private val granted = PermissionResult(PermissionStatus.GRANTED)
    private val permanent = PermissionResult(PermissionStatus.PERMANENTLY_DENIED)
    private val approximate = PermissionResult(PermissionStatus.GRANTED, LocationPermissionAccuracy.APPROXIMATE)

    @Test
    fun `when current permission is granted then request returns without launching or pending state`() = runTest {
        val launches = mutableListOf<Boolean>()
        var checks = 0
        assertEquals(approximate, session.request(PermissionKind.LOCATION, { checks++; approximate }, launches::add))
        assertEquals(1, checks)
        assertEquals(emptyList(), launches)
        assertNull(session.pendingKind)
    }

    @Test
    fun `when dialog completes then all same kind waiters receive exact result and other snapshot entries survive`() = runTest {
        val launches = mutableListOf<Boolean>()
        session.publish(mapOf(PermissionKind.LOCATION to approximate))
        val first = async { session.request(PermissionKind.CAMERA, { denied }, launches::add) }
        val second = async { session.request(PermissionKind.CAMERA, { error("Coalesced request must not recheck") }, launches::add) }
        runCurrent()
        assertEquals(PermissionKind.CAMERA, session.pendingKind)
        assertEquals(listOf(false), launches)
        assertFalse(first.isCompleted)
        assertFalse(second.isCompleted)

        session.onPermissionsResult(permanent)
        assertEquals(permanent, first.await())
        assertEquals(permanent, second.await())
        assertNull(session.pendingKind)
        assertEquals(mapOf(PermissionKind.LOCATION to approximate, PermissionKind.CAMERA to permanent), session.changes.value)
        session.onPermissionsResult(granted) // Stale callback with no active request is ignored.
        assertEquals(permanent, session.changes.value[PermissionKind.CAMERA])
    }

    @Test
    fun `when initiating waiter cancels then retained reply coalesces later waiter without relaunch`() = runTest {
        val launches = mutableListOf<Boolean>()
        val first = async { session.request(PermissionKind.LOCATION, { denied }, launches::add) }
        runCurrent()
        first.cancelAndJoin()
        assertEquals(PermissionKind.LOCATION, session.pendingKind)
        val next = async { session.request(PermissionKind.LOCATION, { error("Must reuse retained request") }, launches::add) }
        runCurrent()
        assertEquals(listOf(false), launches)
        assertFalse(next.isCompleted)

        session.onPermissionsResult(approximate)
        assertEquals(approximate, next.await())
        assertEquals(mapOf(PermissionKind.LOCATION to approximate), session.changes.value)
        assertNull(session.pendingKind)
    }

    @Test
    fun `when a coalesced waiter cancels then original waiter still receives dialog result`() = runTest {
        val launches = mutableListOf<Boolean>()
        val first = async { session.request(PermissionKind.CAMERA, { denied }, launches::add) }
        val second = async { session.request(PermissionKind.CAMERA, { denied }, launches::add) }
        runCurrent()
        second.cancelAndJoin()
        session.onPermissionsResult(granted)
        assertEquals(granted, first.await())
        assertEquals(listOf(false), launches)
        assertEquals(mapOf(PermissionKind.CAMERA to granted), session.changes.value)
    }

    @Test
    fun `when different kind queues behind dialog then it checks fresh status only after first completes`() = runTest {
        val launches = mutableListOf<String>()
        var locationChecks = 0
        var currentLocation = denied
        val camera = async { session.request(PermissionKind.CAMERA, { denied }) { launches += "camera:$it" } }
        val location = async { session.request(PermissionKind.LOCATION, { locationChecks++; currentLocation }) { launches += "location:$it" } }
        runCurrent()
        assertEquals(0, locationChecks)
        assertEquals(listOf("camera:false"), launches)
        currentLocation = approximate
        session.onPermissionsResult(granted)

        assertEquals(granted, camera.await())
        assertEquals(approximate, location.await())
        assertEquals(1, locationChecks)
        assertEquals(listOf("camera:false"), launches)
        assertNull(session.pendingKind)
    }

    @Test
    fun `when different kind still denied then second dialog launches only after first and same kind queue coalesces`() = runTest {
        val launches = mutableListOf<String>()
        val camera = async { session.request(PermissionKind.CAMERA, { denied }) { launches += "camera:$it" } }
        val location = async { session.request(PermissionKind.LOCATION, { denied }) { launches += "location:$it" } }
        val sameLocation = async { session.request(PermissionKind.LOCATION, { denied }) { launches += "duplicate:$it" } }
        runCurrent()
        assertEquals(listOf("camera:false"), launches)
        session.onPermissionsResult(granted)
        runCurrent()
        assertEquals(granted, camera.await())
        assertEquals(PermissionKind.LOCATION, session.pendingKind)
        assertEquals(listOf("camera:false", "location:false"), launches)
        assertFalse(location.isCompleted)
        assertFalse(sameLocation.isCompleted)
        session.onPermissionsResult(approximate)
        assertEquals(approximate, location.await())
        assertEquals(approximate, sameLocation.await())
        assertEquals(mapOf(PermissionKind.CAMERA to granted, PermissionKind.LOCATION to approximate), session.changes.value)
    }

    @Test
    fun `when settings request is pending then only background followed by resume with matching snapshot completes`() = runTest {
        val launches = mutableListOf<Boolean>()
        val request = async { session.request(PermissionKind.LOCATION, { permanent }, launches::add) }
        runCurrent()
        assertEquals(listOf(true), launches)
        session.onPermissionsResult(approximate)
        session.onHostResume(mapOf(PermissionKind.LOCATION to approximate))
        runCurrent()
        assertFalse(request.isCompleted, "Initial host resume and dialog callbacks must not finish settings")
        assertEquals(PermissionKind.LOCATION, session.pendingKind)

        session.onHostBackground()
        session.onHostResume(mapOf(PermissionKind.CAMERA to granted))
        runCurrent()
        assertFalse(request.isCompleted, "Missing requested kind cannot resolve settings")
        session.onHostResume(mapOf(PermissionKind.CAMERA to granted, PermissionKind.LOCATION to approximate))
        assertEquals(approximate, request.await())
        assertNull(session.pendingKind)
        assertEquals(mapOf(PermissionKind.CAMERA to granted, PermissionKind.LOCATION to approximate), session.changes.value)
    }

    @Test
    fun `when returning from settings unchanged then denial completes instead of hanging or claiming grant`() = runTest {
        val request = async { session.request(PermissionKind.CAMERA, { permanent }) { assertTrue(it) } }
        runCurrent()
        session.onHostBackground()
        session.onHostResume(mapOf(PermissionKind.CAMERA to permanent))
        assertEquals(permanent, request.await())
        assertNull(session.pendingKind)
    }

    @Test
    fun `when launcher throws then pending clears and another request can launch`() = runTest {
        val failure = IllegalStateException("no launcher")
        val caught = assertFailsWith<IllegalStateException> {
            session.request(PermissionKind.CAMERA, { denied }) { throw failure }
        }
        assertEquals(failure.message, caught.message)
        assertNull(session.pendingKind)
        val launches = mutableListOf<Boolean>()
        val retry = async { session.request(PermissionKind.CAMERA, { denied }, launches::add) }
        runCurrent()
        assertEquals(listOf(false), launches)
        session.onPermissionsResult(granted)
        assertEquals(granted, retry.await())
    }

    @Test
    fun `when ViewModelStore clears then pending and queued callers cancel and future requests reject`() = runTest {
        val store = ViewModelStore()
        store.put("permissions", session)
        val launches = mutableListOf<Boolean>()
        val camera = async { session.request(PermissionKind.CAMERA, { denied }, launches::add) }
        val queued = async { session.request(PermissionKind.LOCATION, { denied }, launches::add) }
        runCurrent()
        store.clear()
        runCurrent()
        assertFailsWith<CancellationException> { camera.await() }
        assertFailsWith<CancellationException> { queued.await() }
        assertNull(session.pendingKind)
        assertEquals(listOf(false), launches)
        assertFailsWith<IllegalStateException> { session.request(PermissionKind.CAMERA, { granted }, launches::add) }
        assertEquals(listOf(false), launches)
    }

    @Test
    fun `when platform snapshot publishes then changes refresh but dialog reply remains pending`() = runTest {
        val initial = mapOf(PermissionKind.CAMERA to denied, PermissionKind.LOCATION to approximate)
        session.publish(initial)
        assertEquals(initial, session.changes.value)
        val request = async { session.request(PermissionKind.CAMERA, { denied }) {} }
        runCurrent()
        val refreshed = mapOf(PermissionKind.CAMERA to granted, PermissionKind.LOCATION to denied)
        session.publish(refreshed)
        runCurrent()
        assertEquals(refreshed, session.changes.value)
        assertFalse(request.isCompleted)
        session.onPermissionsResult(granted)
        assertEquals(granted, request.await())
        assertEquals(refreshed, session.changes.value)
    }
}
