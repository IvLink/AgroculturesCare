package link.agroculturescare.push

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import link.agroculturescare.core.error.rethrowIfUnrecoverable
import link.agroculturescare.greenhouse.model.GreenhousePushUseCases
import link.agroculturescare.greenhouse.model.PushErrorKeys
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.greenhouse.model.SiteAccessErrorKeys
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class PushRegistrationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params), KoinComponent {
    private val useCases: GreenhousePushUseCases by inject()
    override suspend fun doWork(): Result = try {
        useCases.sync.execute(Unit).fold(
            onSuccess = { if (it.syncPending) Result.retry() else Result.success() },
            onFailure = { when ((it as? BusinessException)?.key) {
                PushErrorKeys.INVALID_BINDING -> Result.failure()
                SiteAccessErrorKeys.REQUIRED -> Result.success() // Explicit API pairing will schedule a fresh sync.
                else -> Result.retry()
            } },
        )
    } catch (failure: Exception) { failure.rethrowIfUnrecoverable(); Result.retry() }
}
