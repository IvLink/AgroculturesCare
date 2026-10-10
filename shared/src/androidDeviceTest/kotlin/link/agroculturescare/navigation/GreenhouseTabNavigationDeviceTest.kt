package link.agroculturescare.navigation

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame

/** Actual shell tab clicks and owner restoration with fake entries, not screen rendering.
 * Requires working Espresso; use the ActivityScenario rendering smoke on API 37.1.
 */
class GreenhouseTabNavigationDeviceTest {
    private val entries = RecordingEntries().also {
        NavigationTestSession.entries = it
        NavigationTestSession.controller = AtomicReference()
        NavigationTestSession.ready = CountDownLatch(1)
    }

    @get:Rule
    val compose = createAndroidComposeRule<NavigationTestActivity>()

    @Test
    fun siteTabOpensGreenhouseAndRestoresItsFlowOwnerAfterSwitchingTabs() {
        compose.onNodeWithText("Участок").performClick().assertIsSelected()
        compose.onNodeWithText("Greenhouse test entry").assertExists()
        val initialProbe = entries.greenhouseProbe.get()
        val initialStore = compose.runOnIdle {
            // Read while active: the old NavBackStackEntry may be destroyed on tab switch.
            val store = entries.greenhouseOwner.get().viewModelStore
            assertNotSame(compose.activity.viewModelStore, store)
            initialProbe.selection = "retained metric selection"
            store
        }

        compose.onNodeWithText("История").performClick().assertIsSelected()
        compose.onNodeWithText("History test entry").assertExists()
        compose.onNodeWithText("Участок").performClick().assertIsSelected()
        compose.onNodeWithText("Greenhouse test entry").assertExists()
        compose.runOnIdle {
            assertSame(initialStore, entries.greenhouseOwner.get().viewModelStore)
            assertSame(initialProbe, entries.greenhouseProbe.get())
            assertEquals("retained metric selection", entries.greenhouseProbe.get().selection)
        }
        compose.onNodeWithText("Камера").performClick().assertIsSelected()
    }
}
