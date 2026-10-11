package link.agroculturescare.permissions

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.pm.PackageManager

/** Test-only Context API seam. No UiAutomation grant/revoke or user-package changes are needed. */
internal class PermissionIntegrationApplicationContext(base: Context, private val state: PermissionIntegrationState) : ContextWrapper(base) {
    override fun getApplicationContext(): Context = this
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
        check(name == "runtime-permission-requests")
        return state.history
    }
    override fun checkPermission(permission: String, pid: Int, uid: Int): Int = when (permission) {
        Manifest.permission.CAMERA, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION ->
            if (permission in state.grants) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        else -> super.checkPermission(permission, pid, uid)
    }
}
