package com.example.arkmobile.library.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.arkmobile.ai.resource.PowerResourceManager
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
 * startup does not enqueue a duplicate. Power Options decides charging and
 * threshold pauses when the scan runs; Android still enforces battery-not-low.
 * Work survives process death. One unfinished source can also resume through
 * LibraryIndexWorker. Neither worker loads the chat model or an embedding
 * model.
 */
class LibraryMaintenanceWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        val summary = FileIngestionManager.scanLibrary(applicationContext)
        if (summary.deferred) {
            // Waiting for a charger is not a retry loop. Plug-in and profile
            // changes enqueue this work again. Heat and low memory still retry.
            val waitForCharger = PowerResourceManager.decision(applicationContext)
                .backgroundNeedsCharging
            if (waitForCharger) Result.success() else Result.retry()
        } else {
            PlantVisualSearch.maybeBuildAsync(applicationContext)
            Result.success()
        }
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
                        // Power Options decides charging/threshold gating when
                        // the scan runs; Android still gates low battery.
                        .setRequiresBatteryNotLow(true)
                        .build(),
                )
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(UNIQUE_WORK, ExistingWorkPolicy.KEEP, request)
        }
    }
}
