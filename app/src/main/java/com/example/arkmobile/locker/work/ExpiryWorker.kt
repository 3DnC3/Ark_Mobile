package com.example.arkmobile.locker.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.room.Room
import androidx.work.*
import com.example.arkmobile.R
import com.example.arkmobile.locker.data.LockerDatabase
import com.example.arkmobile.locker.ui.daysUntil
import com.example.arkmobile.locker.ui.formatDate
import java.util.concurrent.TimeUnit

/**
 * Daily check for items expiring within the next 7 days; posts a local
 * notification per item. Reads the same Room database the UI uses.
 */
class ExpiryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val db = Room.databaseBuilder(applicationContext, LockerDatabase::class.java, "locker.db").build()
        return try {
            val items = db.itemDao().allItems()
                .asSequence()
                .filter { it.expirationDate != null }
                .filter { ((daysUntil(it.expirationDate!!)) in (0..7)) }
                .toList()
            if (items.isNotEmpty()) {
                val manager = applicationContext.getSystemService(NotificationManager::class.java)
                val channelId = "locker_expiry"
                manager.createNotificationChannel(
                    NotificationChannel(
                        channelId, "Locker expiry reminders",
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ),
                )
                items.forEach { item ->
                    val notif = NotificationCompat.Builder(applicationContext, channelId)
                        .setSmallIcon(R.mipmap.ic_launcher)
                        .setContentTitle("Locker expiry reminder")
                        .setContentText("${item.name} expires on ${formatDate(item.expirationDate!!)}")
                        .setAutoCancel(true)
                        .build()
                    manager.notify(item.id.toInt(), notif)
                }
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        } finally {
            db.close()
        }
    }

    companion object {
        private const val UNIQUE_WORK = "locker-expiry-reminders"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ExpiryWorker>(1, TimeUnit.DAYS).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(UNIQUE_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
