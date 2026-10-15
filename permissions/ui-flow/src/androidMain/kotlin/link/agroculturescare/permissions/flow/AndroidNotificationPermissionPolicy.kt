package link.agroculturescare.permissions.flow

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import link.agroculturescare.permissions.model.PermissionResult
import link.agroculturescare.permissions.model.PermissionStatus

/** Shared read-only policy for the root permission host and background notification delivery. */
object AndroidNotificationPermissionPolicy {
    fun read(context: Context): PermissionResult {
        val enabled = context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        val granted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return PermissionResult(when {
            enabled && granted -> PermissionStatus.GRANTED
            Build.VERSION.SDK_INT < 33 || granted -> PermissionStatus.PERMANENTLY_DENIED
            else -> PermissionStatus.DENIED
        })
    }
}
