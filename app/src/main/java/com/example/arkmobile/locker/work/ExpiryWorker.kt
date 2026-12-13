package com.example.arkmobile.locker.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.room.Room
import androidx.work.*
import com.example.arkmobile.R
import com.example.arkmobile.locker.data.LockerDatabase
import com.example.arkmobile.locker.ui.LockerActivity
import com.example.arkmobile.locker.ui.daysUntil
import com.example.arkmobile.locker.ui.formatDate
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * Daily check for items expiring within the next 7 days; posts a local
 * notification per item. Reads the same Room database the UI uses.
 */
class ExpiryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        // On API 33+ a denied POST_NOTIFICATIONS makes notify() a silent no-op;
        // do not burn retries (or database work) in that case.
        if (!NotificationManagerCompat.from(applicationContext).areNotificationsEnabled()) {
            return Result.success()
        }

        var db: LockerDatabase? = null
        return try {
            db = Room.databaseBuilder(applicationContext, LockerDatabase::class.java, "locker.db").build()
            val items = db.itemDao().allItems()
                .asSequence()
                .filter { it.expirationDate != null }
                .filter { ((daysUntil(it.expirationDate!!)) in (0..7)) }
                .toList()
            if (items.isNotEmpty()) {
                val manager = applicationContext.getSystemService(NotificationManager::class.java)
                    ?: return Result.success()
                val channelId = "locker_expiry"
                manager.createNotificationChannel(
                    NotificationChannel(
                        channelId, "Locker expiry reminders",
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ),
                )
                val openLocker = PendingIntent.getActivity(
                    applicationContext,
                    0,
                    LockerActivity.createIntent(applicationContext, isRedFilterActive = false),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                items.forEach { item ->
                    val notif = NotificationCompat.Builder(applicationContext, channelId)
                        .setSmallIcon(R.mipmap.ic_launcher)
                        .setContentTitle("Locker expiry reminder")
                        .setContentText("${item.name} expires on ${formatDate(item.expirationDate!!)}")
                        .setContentIntent(openLocker)
                        .setAutoCancel(true)
                        .build()
                    manager.notify(notificationIdFor(item.id), notif)
                }
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Timber.w(error, "locker expiry check failed")
            // Retry transient failures a few times; a permanently broken row
            // or database should not retry forever in the background.
            if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.failure()
        } finally {
            db?.close()
        }
    }

    private fun notificationIdFor(id: Long): Int = (id xor (id ushr 32)).toInt()

    companion object {
        private const val UNIQUE_WORK = "locker-expiry-reminders"
        private const val MAX_RETRIES = 3

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ExpiryWorker>(1, TimeUnit.DAYS).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(UNIQUE_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
