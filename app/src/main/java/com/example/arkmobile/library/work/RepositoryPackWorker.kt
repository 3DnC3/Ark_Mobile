package com.example.arkmobile.library.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.arkmobile.ai.resource.PowerResourceManager
import com.example.arkmobile.library.RepositoryPacks
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * First-run background install of the zip document packs in the GitHub
 * `Repositories` folder. The files are downloaded, unpacked into the library,
 * and indexed without user input. Runs when a network is available and the
 * battery is not low; a finished install makes later runs a no-op.
 */
class RepositoryPackWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        val decision = PowerResourceManager.decision(applicationContext)
        if (!decision.backgroundIndexingAllowed) {
            // A charger wait must not keep waking the radio. The next launch
            // or a plug-in enqueues this job again.
            if (decision.backgroundNeedsCharging) Result.success() else Result.retry()
        } else if (RepositoryPacks.sync(applicationContext)) {
            Result.success()
        } else if (runAttemptCount < MAX_RETRIES) {
            Result.retry()
        } else {
            Result.failure()
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Timber.w(error, "repository pack sync failed")
        if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.failure()
    }

    companion object {
        private const val UNIQUE_WORK = "repository-packs-sync"
        private const val MAX_RETRIES = 5

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<RepositoryPackWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .setRequiresBatteryNotLow(true)
                        .build(),
                )
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    30,
                    TimeUnit.SECONDS,
                )
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(UNIQUE_WORK, ExistingWorkPolicy.KEEP, request)
        }
    }
}
