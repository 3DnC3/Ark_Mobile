package com.example.arkmobile.library.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.arkmobile.identify.PlantVisualSearch
import com.example.arkmobile.library.FileIngestionManager
import kotlinx.coroutines.CancellationException
import timber.log.Timber

/**
 * Startup reconciliation for the library, then the plant-photo visual index.
 *
 * The scan compares files on disk with the index and extracts only sources
 * that still need keyword work. Finished sources are not rebuilt. Scheduled
 * from the application, not an activity. The unique name is kept, so a second
 * startup does not enqueue a duplicate. Work runs while charging and the
 * battery is not low, and it survives process death. One unfinished source
 * can also resume through LibraryIndexWorker. Neither worker loads the
 * chat model or an embedding model.
 */
class LibraryMaintenanceWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        FileIngestionManager.scanLibrary(applicationContext)
        PlantVisualSearch.maybeBuildAsync(applicationContext)
        Result.success()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Timber.w(error, "library maintenance failed")
        if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.failure()
    }

    companion object {
        private const val UNIQUE_WORK = "library-maintenance"
        private const val MAX_RETRIES = 3

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<LibraryMaintenanceWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiresCharging(true)
                        .setRequiresBatteryNotLow(true)
                        .build(),
                )
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(UNIQUE_WORK, ExistingWorkPolicy.KEEP, request)
        }
    }
}
