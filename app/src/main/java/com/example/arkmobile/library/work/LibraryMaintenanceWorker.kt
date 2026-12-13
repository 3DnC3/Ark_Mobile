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
 * Deferred library maintenance: indexes files copied into library storage
 * (USB/computer/SAF) that no arrival path tagged, then resumes the
 * plant-photo visual index.
 *
 * This used to run in a process-scoped coroutine on every app launch,
 * alongside an eager LLM preload. WorkManager runs it only while charging
 * and not under memory pressure, and survives process death.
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
