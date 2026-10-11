package link.agroculturescare.permissions

import android.Manifest
import android.content.Intent
import android.provider.Settings
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import link.agroculturescare.permissions.flow.PermissionSessionViewModel
import link.agroculturescare.permissions.model.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import kotlin.test.*

/** Real host/delegate lifecycle on a device; permission/settings UI is replaced by test-only seams. */
@RunWith(AndroidJUnit4::class)
class PermissionHostIntegrationDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val granted = PermissionResult(PermissionStatus.GRANTED)
    private val denied = PermissionResult(PermissionStatus.DENIED)
    private val permanent = PermissionResult(PermissionStatus.PERMANENTLY_DENIED)
    private val approximate = PermissionResult(PermissionStatus.GRANTED, LocationPermissionAccuracy.APPROXIMATE)

    @Test
    fun automaticCameraRequestAndManualDuringInitializationProduceOneLaunchAndOneGrantDelivery() = withScenario { state, scenario ->
        awaitLaunches(state, 1)
        compose.onNodeWithTag("request-first").performClick() // Initial dialog still pending; guard ignores this.
        compose.runOnIdle {
            assertEquals(emptyList(), state.delivered("first"))
            assertEquals(1, state.registry.launches.size)
            assertEquals(listOf(Manifest.permission.CAMERA), state.registry.launches.single().permissions)
            state.grants += Manifest.permission.CAMERA
            state.registry.respond(0, state.grants)
        }
        awaitDeliveries(state, "first", 1)
        compose.onNodeWithTag("status-first").assertTextEquals("GRANTED:NONE")
        scenario.moveToState(Lifecycle.State.CREATED).moveToState(Lifecycle.State.RESUMED)
        compose.runOnIdle {
            assertEquals(listOf(granted), state.delivered("first"))
            assertEquals(1, state.registry.launches.size)
        }
    }

    @Test
    fun automaticDeniedCallbackIsDeliveredOnceWithoutRelaunchOrSettingsJump() = withScenario { state, _ ->
        awaitLaunches(state, 1)
        compose.runOnIdle {
            state.rationale += Manifest.permission.CAMERA
            state.registry.respond(0, emptySet())
        }
        awaitDeliveries(state, "first", 1)
        compose.onNodeWithTag("status-first").assertTextEquals("DENIED:NONE")
        compose.runOnIdle {
            assertEquals(listOf(denied), state.delivered("first"))
            assertEquals(1, state.registry.launches.size)
            assertEquals(emptyList(), state.settings.toList())
        }
    }

    @Test
    fun sameKindDelegatesCoalesceAndRootLauncherSurvivesNavigationAwayAndBack() = withScenario(PermissionIntegrationState(twins = true)) { state, scenario ->
        awaitLaunches(state, 1)
        compose.runOnIdle {
            assertNotSame(state.rootStore.get(), state.destinationStore.get())
            assertEquals(PermissionKind.CAMERA, state.rootSession.get().pendingKind)
        }
        scenario.onActivity {
            assertSame(state.rootSession.get(), ViewModelProvider(it)[PermissionSessionViewModel::class.java])
        }
        compose.onNodeWithTag("navigate-other").performClick()
        compose.onNodeWithTag("other-destination").assertTextEquals("Unrelated destination")
        compose.onNodeWithTag("navigate-camera").performClick()
        compose.runOnIdle {
            assertEquals(1, state.registry.launches.size)
            assertEquals(emptyList(), state.deliveries.toList())
            state.grants += Manifest.permission.CAMERA
            state.registry.respond(0, state.grants)
        }
        awaitDeliveries(state, "first", 1)
        awaitDeliveries(state, "second", 1)
        compose.onNodeWithTag("status-first").assertTextEquals("GRANTED:NONE")
        compose.onNodeWithTag("status-second").assertTextEquals("GRANTED:NONE")
        compose.runOnIdle {
            assertEquals(listOf(granted), state.delivered("first"))
            assertEquals(listOf(granted), state.delivered("second"))
            assertEquals(1, state.registry.launches.size)
        }
    }

    @Test
    fun pendingRequestSurvivesActivityRecreationWithSameActivityStoreSessionAndNoSecondLaunch() = withScenario { state, scenario ->
        awaitLaunches(state, 1)
        val session = compose.runOnIdle { state.rootSession.get() }
        val store = compose.runOnIdle { state.rootStore.get() }
        scenario.recreate()
        compose.waitUntil(5_000) { state.rootSession.get() === session && state.destinationStore.get() != null }
        scenario.onActivity {
            assertSame(store, it.viewModelStore)
            assertSame(session, ViewModelProvider(it)[PermissionSessionViewModel::class.java])
        }
        compose.runOnIdle {
            assertEquals(PermissionKind.CAMERA, session.pendingKind)
            assertEquals(1, state.registry.launches.size)
            assertEquals(emptyList(), state.delivered("first"), "Recreation must keep waiting for the original dialog")
            state.grants += Manifest.permission.CAMERA
            state.registry.respond(0, state.grants)
        }
        awaitDeliveries(state, "first", 1)
        compose.onNodeWithTag("status-first").assertTextEquals("GRANTED:NONE")
        compose.runOnIdle {
            assertEquals(listOf(granted), state.delivered("first"))
            assertNull(session.pendingKind)
            assertEquals(1, state.registry.launches.size)
        }
    }

    @Test
    fun hostResumeRechecksGrantAndRevocationWithoutAutomaticRequestWhenDisabled() = withScenario(PermissionIntegrationState(automatic = false)) { state, scenario ->
        awaitDeliveries(state, "first", 1)
        scenario.moveToState(Lifecycle.State.CREATED)
        state.grants += Manifest.permission.CAMERA
        scenario.moveToState(Lifecycle.State.RESUMED)
        awaitDeliveries(state, "first", 2)
        compose.onNodeWithTag("status-first").assertTextEquals("GRANTED:NONE")
        scenario.moveToState(Lifecycle.State.CREATED)
        state.grants.clear() // Context seam only: never revokes OS/user-package permissions.
        scenario.moveToState(Lifecycle.State.RESUMED)
        awaitDeliveries(state, "first", 3)
        compose.onNodeWithTag("status-first").assertTextEquals("DENIED:NONE")
        compose.runOnIdle {
            assertEquals(listOf(denied, granted, denied), state.delivered("first"))
            assertEquals(emptyList(), state.registry.launches.toList())
        }
    }

    @Test
    fun manualAlreadyGrantedRefreshDeliversExactlyOncePerActionWithoutLauncherOrDuplicateSnapshotDelivery() {
        val state = PermissionIntegrationState().apply { grants += Manifest.permission.CAMERA }
        withScenario(state) { state, scenario ->
            awaitDeliveries(state, "first", 1)
            compose.onNodeWithTag("request-first").performClick()
            awaitDeliveries(state, "first", 2)
            scenario.moveToState(Lifecycle.State.CREATED).moveToState(Lifecycle.State.RESUMED)
            compose.runOnIdle { assertEquals(listOf(granted, granted), state.delivered("first")) }
            compose.onNodeWithTag("request-first").performClick()
            awaitDeliveries(state, "first", 3)
            compose.runOnIdle {
                assertEquals(listOf(granted, granted, granted), state.delivered("first"))
                assertEquals(emptyList(), state.registry.launches.toList())
                assertEquals(emptyList(), state.settings.toList())
            }
        }
    }

    @Test
    fun coarseOnlyLocationCallbackIsAcceptedAndManualRefreshDoesNotAskForPrecision() = withScenario(PermissionIntegrationState(startRoute = "location")) { state, _ ->
        awaitLaunches(state, 1)
        compose.runOnIdle {
            assertEquals(listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION), state.registry.launches.single().permissions)
            state.grants += Manifest.permission.ACCESS_COARSE_LOCATION
            state.registry.respond(0, state.grants)
        }
        awaitDeliveries(state, "first", 1)
        compose.onNodeWithTag("status-first").assertTextEquals("GRANTED:APPROXIMATE")
        compose.onNodeWithTag("request-first").performClick()
        awaitDeliveries(state, "first", 2)
        compose.runOnIdle {
            assertEquals(listOf(approximate, approximate), state.delivered("first"))
            assertEquals(1, state.registry.launches.size)
        }
    }

    @Test
    fun permanentDenialDoesNotAutomaticallyOpenSettingsAndManualSettingsResultWaitsForHostBackgroundAndResume() = withScenario(PermissionIntegrationState(permanentCamera = true)) { state, scenario ->
        awaitDeliveries(state, "first", 1)
        compose.runOnIdle {
            assertEquals(listOf(permanent), state.delivered("first"))
            assertEquals(emptyList(), state.registry.launches.toList())
            assertEquals(emptyList(), state.settings.toList())
        }
        compose.onNodeWithTag("request-first").performClick()
        compose.waitUntil(5_000) { state.settings.size == 1 }
        compose.runOnIdle {
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, state.settings.single().action)
            assertEquals("package:${InstrumentationRegistry.getInstrumentation().context.packageName}", state.settings.single().data.toString())
            assertEquals(PermissionKind.CAMERA, state.rootSession.get().pendingKind)
            assertEquals(listOf(permanent), state.delivered("first"))
        }
        scenario.moveToState(Lifecycle.State.CREATED)
        state.grants += Manifest.permission.CAMERA
        scenario.moveToState(Lifecycle.State.RESUMED)
        awaitDeliveries(state, "first", 2)
        compose.onNodeWithTag("status-first").assertTextEquals("GRANTED:NONE")
        compose.runOnIdle {
            assertEquals(listOf(permanent, granted), state.delivered("first"))
            assertNull(state.rootSession.get().pendingKind)
            assertEquals(1, state.settings.size)
            assertEquals(emptyList(), state.registry.launches.toList())
        }
    }

    private fun awaitLaunches(state: PermissionIntegrationState, count: Int) {
        compose.waitUntil(5_000) { state.registry.launches.size >= count }
        compose.runOnIdle { assertEquals(count, state.registry.launches.size) }
    }

    private fun awaitDeliveries(state: PermissionIntegrationState, id: String, count: Int) {
        compose.waitUntil(5_000) { state.delivered(id).size >= count }
        compose.runOnIdle { assertEquals(count, state.delivered(id).size) }
    }

    private fun withScenario(
        state: PermissionIntegrationState = PermissionIntegrationState(),
        block: (PermissionIntegrationState, ActivityScenario<PermissionIntegrationActivity>) -> Unit,
    ) {
        val originalGlobal = GlobalContext.getOrNull()
        PermissionIntegrationTestSession.state = state
        val context = InstrumentationRegistry.getInstrumentation().context
        try {
            ActivityScenario.launch<PermissionIntegrationActivity>(Intent(context, PermissionIntegrationActivity::class.java)).use { scenario ->
                block(state, scenario)
            }
        } finally {
            state.dispose()
            PermissionIntegrationTestSession.state = null
            assertSame(originalGlobal, GlobalContext.getOrNull(), "Permission fixture must leave the global graph untouched")
        }
    }
}
