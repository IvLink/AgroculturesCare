package link.agroculturescare.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import link.agroculturescare.core.error.rethrowIfUnrecoverable

class SiteMessagingService : FirebaseMessagingService(), KoinComponent {
    private val notifications: SiteNotificationPoster by inject()
    private val scheduler: link.agroculturescare.domain.PushSyncScheduler by inject()
    override fun onRegistered(installationId: String) { scheduler.schedule() }
    override fun onMessageReceived(message: RemoteMessage) {
        try { notifications.post(message.data) }
        catch (failure: Exception) {
            failure.rethrowIfUnrecoverable()
            // Permission can be revoked after the check; disk/key failures also must not crash the app.
            android.util.Log.w("SitePush", "Notification unavailable (${failure.javaClass.simpleName})")
        }
    }
}
