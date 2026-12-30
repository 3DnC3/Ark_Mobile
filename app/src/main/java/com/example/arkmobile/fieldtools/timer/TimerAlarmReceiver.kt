package com.example.arkmobile.fieldtools.timer

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.example.arkmobile.R

class TimerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(TimerAlerts.EXTRA_ID, Long.MIN_VALUE)
        val ends = intent.getLongExtra(TimerAlerts.EXTRA_ENDS, Long.MIN_VALUE)
        if (id == Long.MIN_VALUE) return
        TimerAlerts.complete(context, id, ends)
    }
}

object TimerAlerts {
    const val CHANNEL_ID = "ark_tool_timers"
    const val EXTRA_ID = "timer_id"
    const val EXTRA_ENDS = "timer_ends"

    @SuppressLint("ScheduleExactAlarm")
    fun schedule(context: Context, timer: Countdown) {
        if (!timer.running || timer.endsAtWall <= 0L) return
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        val pending = pending(context, timer.id, timer.endsAtWall)
        try {
            val exactAllowed = Build.VERSION.SDK_INT < 31 || alarm.canScheduleExactAlarms()
            if (exactAllowed) {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, timer.endsAtWall, pending)
            } else {
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, timer.endsAtWall, pending)
            }
        } catch (_: SecurityException) {
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, timer.endsAtWall, pending)
        }
    }

    fun cancel(context: Context, id: Long) {
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        alarm.cancel(pending(context, id, 0L))
    }

    fun complete(context: Context, id: Long, endsAtWall: Long) {
        val store = TimerStore(context)
        val timers = store.loadTimers()
        val timer = timers.find { it.id == id } ?: return
        if (!timer.running || !sameDeadline(timer.endsAtWall, endsAtWall)) return
        store.saveTimers(timers.map { if (it.id == id) it.finished() else it })
        cancel(context, id)
        notify(context, id, timer.name)
    }

    fun notify(context: Context, id: Long, name: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 33) {
            val allowed = context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!allowed) return
        }
        ensureChannel(manager)
        val open = PendingIntent.getActivity(
            context,
            id.toInt(),
            Intent(context, TimerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tool_timer)
            .setContentTitle("Timer finished")
            .setContentText(name.ifBlank { "Timer" })
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        manager.notify(id.toInt(), notification)
    }

    private fun ensureChannel(manager: NotificationManager) {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Tool timers",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Sounds when a Tools timer finishes. Follows the phone's sound and Do Not Disturb settings."
        }
        manager.createNotificationChannel(channel)
    }

    private fun pending(context: Context, id: Long, endsAtWall: Long): PendingIntent {
        val intent = Intent(context, TimerAlarmReceiver::class.java)
            .putExtra(EXTRA_ID, id)
            .putExtra(EXTRA_ENDS, endsAtWall)
        return PendingIntent.getBroadcast(
            context,
            id.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
