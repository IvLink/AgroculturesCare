package link.agroculturescare.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavBackStackEntry

/** Platform entries receive real back-stack owners; the common shell only connects routes. */
interface AppFlowEntries {
    @Composable fun Scan(owner: NavBackStackEntry, onDisease: (String) -> Unit)
    @Composable fun Diagnosis(owner: NavBackStackEntry, requestId: String, disease: String, onReset: () -> Unit)
    @Composable fun Agent(owner: NavBackStackEntry, onDisease: (String) -> Unit)
    @Composable fun History(owner: NavBackStackEntry, onDisease: (String) -> Unit)
    @Composable fun Greenhouse(owner: NavBackStackEntry)
    @Composable fun Greenhouse(owner: NavBackStackEntry, notificationRequestId: String?) { Greenhouse(owner) }
}
