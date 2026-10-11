package link.agroculturescare.permissions

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import link.agroculturescare.di.permissionsDomainModule
import link.agroculturescare.permissions.flow.PermissionSessionViewModel
import link.agroculturescare.permissions.flow.di.permissionsUiFlowModule
import link.agroculturescare.permissions.model.PermissionResult
import org.koin.dsl.koinApplication

/** Retained by the test, not an Activity: only test application context and recording state. */
internal class PermissionIntegrationState(
    val startRoute: String = "camera",
    val automatic: Boolean = true,
    val twins: Boolean = false,
    val permanentCamera: Boolean = false,
) {
    val container = koinApplication { modules(permissionsDomainModule, permissionsUiFlowModule) }
    val registry = RecordingPermissionRegistry()
    val grants: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val rationale: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val deliveries = CopyOnWriteArrayList<Delivery>()
    val settings = CopyOnWriteArrayList<Intent>()
    val rootSession = AtomicReference<PermissionSessionViewModel>()
    val rootStore = AtomicReference<ViewModelStore>()
    val destinationStore = AtomicReference<ViewModelStore>()
    private val preferenceName = "qa-permission-host-${UUID.randomUUID()}"
    lateinit var history: SharedPreferences
        private set
    lateinit var application: PermissionIntegrationApplicationContext
        private set

    fun prepare(context: Context) {
        if (::application.isInitialized) return
        val testPackage = InstrumentationRegistry.getInstrumentation().context.packageName
        check(context.packageName == testPackage && testPackage != "link.agroculturescare") {
            "Permission fixture must run in the test APK, never the user application"
        }
        history = context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE)
        check(history.edit().clear().commit())
        if (permanentCamera) check(history.edit().putBoolean("CAMERA", true).commit())
        application = PermissionIntegrationApplicationContext(context.applicationContext, this)
    }

    fun delivered(id: String): List<PermissionResult> = deliveries.filter { it.id == id }.map { it.result }

    fun dispose() {
        container.close()
        if (::history.isInitialized) check(history.edit().clear().commit())
        rootStore.set(null)
        destinationStore.set(null)
        rootSession.set(null)
    }

    class Delivery(val id: String, val result: PermissionResult)
}
