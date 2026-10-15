package link.agroculturescare.permissions.flow

import android.Manifest
import android.app.Activity
import android.os.Build
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import link.agroculturescare.permissions.model.*

/** Ephemeral root-UI binding. Only application context is retained; Activity/launcher are detached. */
internal class AndroidPermissionRequester(context: Context, private val session: PermissionSessionViewModel) : PermissionProvider {
    private val context = context.applicationContext
    private val history = this.context.getSharedPreferences("runtime-permission-requests", Context.MODE_PRIVATE)
    private var activity: Activity? = null
    private var launcher: ((Array<String>) -> Unit)? = null
    override val changes get() = session.changes

    fun attach(activity: Activity?, launcher: (Array<String>) -> Unit) {
        this.activity = activity
        this.launcher = launcher
        refresh()
    }

    fun detach() {
        activity = null
        launcher = null
    }

    override fun check(kind: PermissionKind): PermissionResult {
        val result = readPermission(kind)
        // Request history is written before launch. Until its callback, no rationale does not
        // mean permanent denial: a recreated delegate must join the retained dialog instead.
        return if (result.status == PermissionStatus.PERMANENTLY_DENIED && session.isRequestingPermissions(kind)) {
            PermissionResult(PermissionStatus.DENIED)
        } else result
    }

    private fun readPermission(kind: PermissionKind): PermissionResult {
        val permissions = kind.androidPermissions()
        fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        if (kind == PermissionKind.NOTIFICATIONS) {
            val result = AndroidNotificationPermissionPolicy.read(context)
            if (result.status != PermissionStatus.DENIED) return result
        }
        if (permissions.any(::granted)) {
            val accuracy = if (kind == PermissionKind.LOCATION) {
                if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) LocationPermissionAccuracy.PRECISE
                else LocationPermissionAccuracy.APPROXIMATE
            } else null
            return PermissionResult(PermissionStatus.GRANTED, accuracy)
        }
        val activity = activity
        val permanent = activity != null && history.getBoolean(kind.name, false) &&
            permissions.none(activity::shouldShowRequestPermissionRationale)
        return PermissionResult(if (permanent) PermissionStatus.PERMANENTLY_DENIED else PermissionStatus.DENIED)
    }

    override suspend fun request(kind: PermissionKind): PermissionResult = withContext(Dispatchers.Main.immediate) {
        session.request(kind, { check(kind) }) { settings ->
            val activity = checkNotNull(activity) { "Permission host has no Activity" }
            val launch = checkNotNull(launcher) { "Permission host is not attached" }
            if (settings) {
                activity.startActivity(if (kind == PermissionKind.NOTIFICATIONS)
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            } else {
                history.edit().putBoolean(kind.name, true).apply()
                launch(kind.androidPermissions())
            }
        }
    }

    fun onResult() {
        val kind = session.pendingKind
        if (kind != null) session.onPermissionsResult(readPermission(kind))
        refresh()
    }

    fun onResume() { session.onHostResume(snapshot()) }
    fun onBackground() { session.onHostBackground() }
    private fun refresh() { session.publish(snapshot()) }
    private fun snapshot() = PermissionKind.entries.associateWith(::check)

    private fun PermissionKind.androidPermissions(): Array<String> = when (this) {
        PermissionKind.CAMERA -> arrayOf(Manifest.permission.CAMERA)
        PermissionKind.LOCATION -> arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        PermissionKind.NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray()
    }
}
