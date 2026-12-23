package com.example.arkmobile.bible

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.arkmobile.MainActivity
import com.example.arkmobile.R
import com.example.arkmobile.library.DownloadStatusIcons
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * Downloads and installs the Bible database in the background after first
 * launch. Progress is shown with an "Updating" foreground notification and
 * mirrored to [BibleDatabaseInstaller.progress] for the in-app screen.
 */
class BibleDatabaseWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (BibleDatabaseInstaller.isInstalled(applicationContext)) {
            BibleDatabaseInstaller.clearError()
            return Result.success()
        }
        createChannel(applicationContext)
        runCatching { setForeground(foregroundInfo(applicationContext, null)) }
            .onFailure { Timber.w(it, "bible: unable to show update notification") }
        var lastPercent: Int? = null
        return try {
            BibleDatabaseInstaller.downloadAndInstall(applicationContext) { percent ->
                if (percent != lastPercent) {
                    lastPercent = percent
                    updateNotification(applicationContext, percent)
                }
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Timber.w(error, "bible: background update failed")
            if (runAttemptCount < MAX_RETRIES) {
                Result.retry()
            } else {
                BibleDatabaseInstaller.recordFailure(
                    error.message ?: "Bible update failed",
                )
                Result.failure()
            }
        }
    }

    companion object {
        const val UNIQUE_WORK = "bible-database-update"
        private const val TAG = "bible-database-update"
        private const val CHANNEL_ID = "ark_bible_update"
        private const val NOTIFICATION_ID = 46
        private const val MAX_RETRIES = 5

        /** Schedules the update when the database is missing or outdated. */
        fun enqueue(context: Context) {
            if (BibleDatabaseInstaller.isInstalled(context)) return
            val request = OneTimeWorkRequestBuilder<BibleDatabaseWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    30,
                    TimeUnit.SECONDS,
                )
                .addTag(TAG)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(UNIQUE_WORK, ExistingWorkPolicy.KEEP, request)
        }

        private fun createChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.bible_update_channel),
                NotificationManager.IMPORTANCE_LOW,
            )
            manager.createNotificationChannel(channel)
        }

        private fun foregroundInfo(context: Context, percent: Int?): ForegroundInfo =
            ForegroundInfo(
                NOTIFICATION_ID,
                buildNotification(context, percent),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )

        private fun buildNotification(context: Context, percent: Int?): Notification {
            val text = if (percent != null) {
                context.getString(R.string.bible_update_downloading, percent)
            } else {
                context.getString(R.string.bible_update_preparing)
            }
            val openApp = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(DownloadStatusIcons.smallIcon(inProgress = true))
                .setContentTitle(context.getString(R.string.bible_updating))
                .setContentText(text)
                .setContentIntent(openApp)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
            if (percent != null) {
                builder.setProgress(100, percent.coerceIn(0, 100), false)
            } else {
                builder.setProgress(0, 0, true)
            }
            return builder.build()
        }

        private fun updateNotification(context: Context, percent: Int?) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            runCatching {
                manager.notify(NOTIFICATION_ID, buildNotification(context, percent))
            }
        }
    }
}
