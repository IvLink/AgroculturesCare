package link.agroculturescare.push

import android.content.Context
import com.google.android.gms.common.GoogleApiAvailabilityLight
import com.google.firebase.FirebaseApp
import link.agroculturescare.BuildConfig
import link.agroculturescare.domain.PushAvailabilityProvider
import link.agroculturescare.greenhouse.model.SiteApiConfig
import link.agroculturescare.permissions.flow.AndroidNotificationPermissionPolicy

class AndroidPushAvailabilityProvider(private val context: Context, private val config: SiteApiConfig) : PushAvailabilityProvider {
    override fun supported() = config.source == link.agroculturescare.greenhouse.model.MeasurementOrigin.SIMULATOR && BuildConfig.FIREBASE_CONFIGURED && config.isConfigured && FirebaseApp.getApps(context).isNotEmpty() &&
        GoogleApiAvailabilityLight.getInstance().isGooglePlayServicesAvailable(context) == 0
    override fun permissionGranted() = AndroidNotificationPermissionPolicy.read(context).isGranted
}
