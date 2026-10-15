package link.agroculturescare.push

import android.content.Context

import com.google.firebase.FirebaseApp
import com.google.firebase.installations.FirebaseInstallations
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.tasks.await
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.rethrowIfUnrecoverable
import link.agroculturescare.domain.PushRegistrationIdProvider
import link.agroculturescare.greenhouse.model.PushErrorKeys

class FirebaseRegistrationIdProvider(private val context: Context) : PushRegistrationIdProvider {
    override suspend fun registrationId(): String = try {
        if (!FirebaseMessaging.getInstance().isAutoInitEnabled) FirebaseMessaging.getInstance().register().await()
        FirebaseInstallations.getInstance().id.await()
    } catch (failure: Exception) {
        failure.rethrowIfUnrecoverable()
        throw BusinessException.WarningException(failure, key = PushErrorKeys.FIREBASE)
    }
    override fun setAutoInit(enabled: Boolean) {
        if (FirebaseApp.getApps(context).isNotEmpty())
            FirebaseMessaging.getInstance().isAutoInitEnabled = enabled
    }
}
