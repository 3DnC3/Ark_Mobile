package com.example.arkmobile.library.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.arkmobile.library.IndexCoordinator
import com.example.arkmobile.library.IndexJob
import com.example.arkmobile.library.IndexSchedule
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * Resumes keyword indexing for one library path.
 *
 * The name is unique per path, so a second request for the same source is
 * kept rather than started twice. Charging and threshold gating come from
 * Power Options; Android still enforces its battery-not-low restriction.
 * A vector batch loads the embedding model and does not load the chat model.
 * A batch that still has articles or passages schedules the next batch.
 * A power pause ends this run without a retry loop. The maintenance scan
 * continues the file when background work is allowed again.
 */
class LibraryIndexWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val relativePath = inputData.getString(KEY_PATH).orEmpty()
        return try {
            when (IndexCoordinator.resume(applicationContext, relativePath)) {
                IndexJob.PAUSED -> Result.success()
                IndexJob.KEYWORD ->
                    if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.failure()
                IndexJob.CONTINUE -> {
                    if (inputData.getBoolean(KEY_NOW, false)) {
                        enqueueNow(applicationContext, relativePath)
                    } else {
                        enqueueContinuation(applicationContext, relativePath)
                    }
                    Result.success()
                }
                else -> Result.success()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Timber.w(error, "library index resume failed")
            if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val KEY_PATH = "relative_path"
        private const val KEY_NOW = "index_now"
        private const val MAX_RETRIES = 3
        private const val START_DELAY_SECONDS = 60L

        fun enqueue(context: Context, relativePath: String) {
            val name = IndexSchedule.workName(relativePath) ?: return
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, request(relativePath, START_DELAY_SECONDS))
        }

        /**
         * Continues a download or import without waiting to charge.
         * Replaces a charging job for the same file so the rest is not stuck.
         */
        fun enqueueNow(context: Context, relativePath: String) {
            val name = IndexSchedule.workName(relativePath) ?: return
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(
                    name,
                    ExistingWorkPolicy.REPLACE,
                    request(relativePath, delaySeconds = 0, requiresCharging = false, indexNow = true),
                )
        }

        /** The next article batch. It starts after this run, without the import delay. */
        fun enqueueContinuation(context: Context, relativePath: String) {
            val name = IndexSchedule.workName(relativePath) ?: return
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(
                    name,
                    ExistingWorkPolicy.APPEND_OR_REPLACE,
                    request(relativePath, 0),
                )
        }

        private fun request(
            relativePath: String,
            delaySeconds: Long,
            requiresCharging: Boolean = false,
            indexNow: Boolean = false,
        ) =
            OneTimeWorkRequestBuilder<LibraryIndexWorker>()
                .setInputData(workDataOf(KEY_PATH to relativePath, KEY_NOW to indexNow))
                .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                .setConstraints(
                    Constraints.Builder().apply {
                        // Charging policy is enforced by Power Options when the
                        // worker runs (and by Android's battery-not-low gate).
                        // Keeping the charging gate out of WorkManager lets a
                        // profile/threshold change take effect without waiting
                        // for a charger or leaving a stale request behind.
                        if (requiresCharging) setRequiresCharging(requiresCharging = true)
                        setRequiresBatteryNotLow(requiresBatteryNotLow = true)
                    }.build(),
                )
                .build()

        fun cancel(context: Context, relativePath: String) {
            val name = IndexSchedule.workName(relativePath) ?: return
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(name)
        }
    }
}
