package link.agroculturescare.permissions.flow

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.provider.Settings
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import link.agroculturescare.permissions.model.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
internal class AndroidPermissionRequesterTest {
    private val denied = PermissionResult(PermissionStatus.DENIED)
    private val granted = PermissionResult(PermissionStatus.GRANTED)
    private val permanent = PermissionResult(PermissionStatus.PERMANENTLY_DENIED)
    private val approximate = PermissionResult(PermissionStatus.GRANTED, LocationPermissionAccuracy.APPROXIMATE)
    private val precise = PermissionResult(PermissionStatus.GRANTED, LocationPermissionAccuracy.PRECISE)

    @Test
    fun `when never requested then no rationale is denied not permanent and attach publishes all three kinds`() = withHost { host ->
        assertEquals(denied, host.requester.check(PermissionKind.CAMERA))
        assertEquals(denied, host.requester.check(PermissionKind.LOCATION))
        assertEquals(mapOf(PermissionKind.CAMERA to denied, PermissionKind.LOCATION to denied, PermissionKind.NOTIFICATIONS to denied), host.requester.changes.value)
        assertSame(host.session.changes, host.requester.changes)
        assertEquals(emptyList(), host.launches)
        assertNull(shadowOf(host.activity).nextStartedActivity)
    }

    @Test
    fun `when camera and only coarse location are granted then check and resume publish exact grant and accuracy`() = withHost { host ->
        shadowOf(host.application).grantPermissions(Manifest.permission.CAMERA, Manifest.permission.ACCESS_COARSE_LOCATION)
        assertEquals(granted, host.requester.check(PermissionKind.CAMERA))
        assertEquals(approximate, host.requester.check(PermissionKind.LOCATION))
        host.requester.onResume()
        assertEquals(mapOf(PermissionKind.CAMERA to granted, PermissionKind.LOCATION to approximate, PermissionKind.NOTIFICATIONS to denied), host.requester.changes.value)

        shadowOf(host.application).denyPermissions(Manifest.permission.CAMERA, Manifest.permission.ACCESS_COARSE_LOCATION)
        host.requester.onResume()
        assertEquals(mapOf(PermissionKind.CAMERA to denied, PermissionKind.LOCATION to denied, PermissionKind.NOTIFICATIONS to denied), host.requester.changes.value)
        assertEquals(emptyList(), host.launches)
    }

    @Test
    fun `when fine location is granted then precision is retained and request does not launch platform UI`() = withHost { host ->
        shadowOf(host.application).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        assertEquals(precise, host.requester.check(PermissionKind.LOCATION))
        assertEquals(precise, host.requester.request(PermissionKind.LOCATION))
        assertEquals(emptyList(), host.launches)
        assertNull(host.session.pendingKind)
        assertFalse(host.history.contains(PermissionKind.LOCATION.name))
    }

    @Test
    fun `when camera requested then launcher receives only camera and callback publishes exact permanent denial`() = withHost { host ->
        val request = async { host.requester.request(PermissionKind.CAMERA) }
        runCurrent()
        assertEquals(listOf(listOf(Manifest.permission.CAMERA)), host.launches)
        assertTrue(host.history.getBoolean(PermissionKind.CAMERA.name, false))
        assertFalse(host.history.contains(PermissionKind.LOCATION.name))
        assertEquals(PermissionKind.CAMERA, host.session.pendingKind)
        assertFalse(request.isCompleted)
        host.requester.onResult()

        assertEquals(permanent, request.await())
        assertNull(host.session.pendingKind)
        assertEquals(mapOf(PermissionKind.CAMERA to permanent, PermissionKind.LOCATION to denied, PermissionKind.NOTIFICATIONS to denied), host.requester.changes.value)
        assertNull(shadowOf(host.activity).nextStartedActivity, "A denial callback must not automatically jump to settings")
    }

    @Test
    fun `when requested camera still has rationale then callback reports ordinary denial not permanent`() = withHost { host ->
        host.activity.rationale += Manifest.permission.CAMERA
        val request = async { host.requester.request(PermissionKind.CAMERA) }
        runCurrent()
        host.requester.onResult()
        assertEquals(denied, request.await())
        assertEquals(denied, host.requester.check(PermissionKind.CAMERA))
        assertEquals(listOf(listOf(Manifest.permission.CAMERA)), host.launches)
    }

    @Test
    fun `when partial location grant callback arrives then coarse is accepted without precision relaunch`() = withHost { host ->
        val request = async { host.requester.request(PermissionKind.LOCATION) }
        runCurrent()
        assertEquals(listOf(listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)), host.launches)
        shadowOf(host.application).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        host.requester.onResult()
        assertEquals(approximate, request.await())
        assertEquals(mapOf(PermissionKind.CAMERA to denied, PermissionKind.LOCATION to approximate, PermissionKind.NOTIFICATIONS to denied), host.requester.changes.value)
        assertEquals(approximate, host.requester.request(PermissionKind.LOCATION))
        assertEquals(1, host.launches.size)
        assertNull(shadowOf(host.activity).nextStartedActivity)
    }

    @Test
    fun `when any denied location permission has rationale then history does not classify whole kind permanent`() = withHost { host ->
        host.history.edit().putBoolean(PermissionKind.LOCATION.name, true).apply()
        host.activity.rationale += Manifest.permission.ACCESS_COARSE_LOCATION
        assertEquals(denied, host.requester.check(PermissionKind.LOCATION))
        host.activity.rationale.clear()
        assertEquals(permanent, host.requester.check(PermissionKind.LOCATION))
        assertEquals(denied, host.requester.check(PermissionKind.CAMERA), "History must be per kind")
        host.requester.detach()
        assertEquals(denied, host.requester.check(PermissionKind.LOCATION), "No retained Activity may be consulted after detach")
    }

    @Test
    fun `when permanent permission is manually requested then settings opens and completes only after background plus resume`() = withHost { host ->
        host.history.edit().putBoolean(PermissionKind.CAMERA.name, true).apply()
        val request = async { host.requester.request(PermissionKind.CAMERA) }
        runCurrent()
        assertEquals(emptyList(), host.launches)
        val intent = assertNotNull(shadowOf(host.activity).nextStartedActivity)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
        assertEquals("package:${host.application.packageName}", intent.data.toString())

        host.requester.onResume()
        host.requester.onResult()
        runCurrent()
        assertFalse(request.isCompleted)
        shadowOf(host.application).grantPermissions(Manifest.permission.CAMERA)
        host.requester.onResume()
        runCurrent()
        assertFalse(request.isCompleted, "Grant snapshot alone cannot finish before settings was backgrounded")
        host.requester.onBackground()
        host.requester.onResume()
        assertEquals(granted, request.await())
        assertEquals(mapOf(PermissionKind.CAMERA to granted, PermissionKind.LOCATION to denied, PermissionKind.NOTIFICATIONS to denied), host.requester.changes.value)
        assertNull(host.session.pendingKind)
        assertNull(shadowOf(host.activity).nextStartedActivity)
    }

    @Test
    fun `when detached request rejects then pending clears and reattached host can request normally`() = withHost { host ->
        host.requester.detach()
        val failed = async { runCatching { host.requester.request(PermissionKind.CAMERA) } }
        runCurrent()
        assertIs<IllegalStateException>(failed.await().exceptionOrNull())
        assertNull(host.session.pendingKind)
        assertEquals(emptyList(), host.launches)
        assertFalse(host.history.contains(PermissionKind.CAMERA.name))

        host.requester.attach(host.activity) { host.launches += it.toList() }
        val retry = async { host.requester.request(PermissionKind.CAMERA) }
        runCurrent()
        shadowOf(host.application).grantPermissions(Manifest.permission.CAMERA)
        host.requester.onResult()
        assertEquals(granted, retry.await())
        assertEquals(listOf(listOf(Manifest.permission.CAMERA)), host.launches)
    }

    @Test
    fun `when host adapter is replaced after waiter cancellation then retained session does not relaunch dialog`() = withHost { host ->
        val first = async { host.requester.request(PermissionKind.LOCATION) }
        runCurrent()
        first.cancelAndJoin()
        host.requester.detach()
        val replacementController = Robolectric.buildActivity(RationaleActivity::class.java).setup()
        val replacementLaunches = mutableListOf<List<String>>()
        val replacement = AndroidPermissionRequester(host.application, host.session)
        try {
            replacement.attach(replacementController.get()) { replacementLaunches += it.toList() }
            assertEquals(denied, replacement.check(PermissionKind.LOCATION),
                "An unfinished dialog is not permanent denial, even when request history is persisted")
            assertEquals(denied, replacement.changes.value[PermissionKind.LOCATION])
            val next = async { replacement.request(PermissionKind.LOCATION) }
            runCurrent()
            assertEquals(PermissionKind.LOCATION, host.session.pendingKind)
            assertEquals(emptyList(), replacementLaunches)
            assertEquals(1, host.launches.size)
            shadowOf(host.application).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
            replacement.onResult()
            assertEquals(approximate, next.await())
            assertNull(host.session.pendingKind)
            assertEquals(mapOf(PermissionKind.CAMERA to denied, PermissionKind.LOCATION to approximate, PermissionKind.NOTIFICATIONS to denied), replacement.changes.value)
        } finally {
            replacement.detach()
            replacementController.pause().stop().destroy()
        }
    }

    @Test
    fun `when adapter is recreated then request history persists in application preferences`() = withHost { host ->
        val first = async { host.requester.request(PermissionKind.CAMERA) }
        runCurrent()
        host.requester.onResult()
        assertEquals(permanent, first.await())
        host.requester.detach()
        val replacement = AndroidPermissionRequester(host.application, host.session)
        try {
            replacement.attach(host.activity) { error("Checking persisted history must not launch UI") }
            assertEquals(permanent, replacement.check(PermissionKind.CAMERA))
            assertEquals(denied, replacement.check(PermissionKind.LOCATION))
            assertEquals(mapOf(PermissionKind.CAMERA to permanent, PermissionKind.LOCATION to denied, PermissionKind.NOTIFICATIONS to denied), replacement.changes.value)
        } finally { replacement.detach() }
    }

    @Test
    fun `when camera and location requests overlap then launcher calls serialize by kind`() = withHost { host ->
        val camera = async { host.requester.request(PermissionKind.CAMERA) }
        val location = async { host.requester.request(PermissionKind.LOCATION) }
        runCurrent()
        assertEquals(listOf(listOf(Manifest.permission.CAMERA)), host.launches)
        shadowOf(host.application).grantPermissions(Manifest.permission.CAMERA)
        host.requester.onResult()
        runCurrent()
        assertEquals(granted, camera.await())
        assertEquals(listOf(listOf(Manifest.permission.CAMERA),
            listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)), host.launches)
        assertEquals(PermissionKind.LOCATION, host.session.pendingKind)
        assertFalse(location.isCompleted)
        shadowOf(host.application).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        host.requester.onResult()
        assertEquals(precise, location.await())
        assertNull(host.session.pendingKind)
    }

    @Test
    fun `when notifications requested on Android 13 then only POST is launched and grant completes`() = withHost { host ->
        val request = async { host.requester.request(PermissionKind.NOTIFICATIONS) }
        runCurrent()
        assertEquals(listOf(listOf(Manifest.permission.POST_NOTIFICATIONS)), host.launches)
        shadowOf(host.application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        host.requester.onResult()
        assertEquals(granted, request.await())
        assertNull(host.session.pendingKind)
        assertEquals(granted, host.requester.changes.value[PermissionKind.NOTIFICATIONS])
        assertEquals(denied, host.requester.changes.value[PermissionKind.CAMERA])
    }
    @Test
    @Config(sdk = [31])
    fun `when notifications enabled on older Android then no runtime permission launcher is used`() = withHost { host ->
        assertEquals(granted, host.requester.check(PermissionKind.NOTIFICATIONS))
        assertEquals(granted, host.requester.request(PermissionKind.NOTIFICATIONS))
        assertEquals(emptyList(), host.launches)
        assertFalse(host.history.contains(PermissionKind.NOTIFICATIONS.name))
    }
    private fun withHost(block: suspend TestScope.(Host) -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val application: Application = RuntimeEnvironment.getApplication()
        val controller = Robolectric.buildActivity(RationaleActivity::class.java).setup()
        val session = PermissionSessionViewModel()
        val store = ViewModelStore().apply { put("permission-session", session) }
        val history = application.getSharedPreferences("runtime-permission-requests", Context.MODE_PRIVATE)
        history.edit().clear().commit() // Robolectric sandbox only, never application/user preferences.
        shadowOf(application).denyPermissions(Manifest.permission.CAMERA,
            Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.POST_NOTIFICATIONS)
        val incoming = object : ContextWrapper(application) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                error("Permission requester must retain/use application context, not incoming UI wrapper")
        }
        val requester = AndroidPermissionRequester(incoming, session)
        val host = Host(application, controller.get(), session, requester, history)
        requester.attach(host.activity) { host.launches += it.toList() }
        try {
            block(host)
        } finally {
            requester.detach()
            store.clear()
            controller.pause().stop().destroy()
            Dispatchers.resetMain()
        }
    }

    private class Host(
        val application: Application,
        val activity: RationaleActivity,
        val session: PermissionSessionViewModel,
        val requester: AndroidPermissionRequester,
        val history: SharedPreferences,
    ) {
        val launches = mutableListOf<List<String>>()
    }

    class RationaleActivity : Activity() {
        val rationale = mutableSetOf<String>()
        override fun shouldShowRequestPermissionRationale(permission: String): Boolean = permission in rationale
    }
}
