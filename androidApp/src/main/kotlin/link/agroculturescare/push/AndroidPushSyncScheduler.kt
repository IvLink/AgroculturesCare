package link.agroculturescare.push

import android.content.Context
import androidx.work.*
import link.agroculturescare.domain.PushSyncScheduler
import java.util.concurrent.TimeUnit

class AndroidPushSyncScheduler(private val context: Context) : PushSyncScheduler {
    override fun schedule() {
        if (!link.agroculturescare.BuildConfig.FIREBASE_CONFIGURED || link.agroculturescare.BuildConfig.GREENHOUSE_API_BASE_URL.isBlank()) return
        WorkManager.getInstance(context).enqueueUniqueWork("site-push-registration", ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<PushRegistrationWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build())
    }
}
