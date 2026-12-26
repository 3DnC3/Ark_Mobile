package com.example.arkmobile.map

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import com.example.arkmobile.R
import com.example.arkmobile.library.DownloadStatusIcons
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/**
 * Keeps turn-by-turn guidance, speech, and rerouting running while the screen is locked.
 * Android only allows that while this foreground service is allowed to read location.
 */
class NavigationGuidanceService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var listener: LocationListener? = null
    private var speech: TextToSpeech? = null
    private var speechReady = false
    private var lastSpoken = ""
    private var lastManeuver = -1
    private var offRouteFixes = 0
    private var lastRerouteAt = 0L
    private var rerouteJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        if (intent?.action == ACTION_STOP) {
            stopGuidance()
            return START_NOT_STICKY
        }
        if (!RouteSession.active) {
            startInForeground(getString(R.string.map_route_notification_idle))
            stopGuidance()
            return START_NOT_STICKY
        }
        ensureSpeech()
        startInForeground(bannerText())
        listen()
        return START_STICKY
    }

    override fun onDestroy() {
        stopListening()
        rerouteJob?.cancel()
        speech?.stop()
        speech?.shutdown()
        speech = null
        super.onDestroy()
    }

    @SuppressLint("MissingPermission")
    private fun listen() {
        if (listener != null) return
        val manager = getSystemService(LocationManager::class.java) ?: return
        val provider = when {
            runCatching { manager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false) ->
                LocationManager.GPS_PROVIDER
            runCatching { manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false) ->
                LocationManager.NETWORK_PROVIDER
            else -> return
        }
        val update = LocationListener { location -> onFix(location) }
        listener = update
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= 31 && provider == LocationManager.GPS_PROVIDER) {
                val request = LocationRequest.Builder(1_000L)
                    .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY)
                    .setMinUpdateIntervalMillis(1_000L)
                    .build()
                manager.requestLocationUpdates(provider, request, mainExecutor, update)
            } else {
                manager.requestLocationUpdates(provider, 1_000L, 0f, update, Looper.getMainLooper())
            }
        }.isSuccess
        if (!started) {
            listener = null
            return
        }
        val last = runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        if (last != null) onFix(last)
    }

    private fun onFix(location: Location) {
        val route = RouteSession.route ?: return
        val at = LonLat(location.longitude, location.latitude)
        val progress = RoadRouter.progress(route, at)
        RouteSession.lastFix = at
        RouteSession.update(progress)
        val notification = bannerText(progress)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, builder(notification).build())
        if (progress.maneuverIndex != lastManeuver || progress.nextInstruction != lastSpoken) {
            lastManeuver = progress.maneuverIndex
            speak(progress.nextInstruction)
        }
        if (!progress.offRoute) {
            offRouteFixes = 0
            return
        }
        offRouteFixes += 1
        val now = android.os.SystemClock.elapsedRealtime()
        if (offRouteFixes < 2 || now - lastRerouteAt < 12_000L || rerouteJob?.isActive == true) return
        val destination = RouteSession.destination ?: return
        lastRerouteAt = now
        rerouteJob = scope.launch {
            val fresh = runCatching {
                RoadGraphs.route(RouteSession.mapPaths.map(::File), at, destination, RouteSession.mode)
            }.getOrNull()
            if (fresh == null || fresh.points.size < 2) {
                speak(getString(R.string.map_route_none))
                return@launch
            }
            RouteSession.replaceRoute(fresh)
            lastManeuver = -1
            speak(getString(R.string.map_route_recalculating))
        }
    }

    private fun ensureSpeech() {
        if (speech != null) return
        speech = TextToSpeech(this) { status ->
            speechReady = status == TextToSpeech.SUCCESS
            if (speechReady) speech?.language = Locale.getDefault()
        }
    }

    private fun speak(text: String) {
        if (!speechReady || text.isBlank() || text == lastSpoken) return
        lastSpoken = text
        speech?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ark-route")
    }

    private fun bannerText(progress: RouteProgress? = RouteSession.progress): String {
        val name = RouteSession.destinationName.ifBlank { getString(R.string.map_route_destination) }
        val current = progress ?: return getString(R.string.map_route_notification_to, name)
        val distance = if (current.distanceToNextMeters < 1000) {
            "${current.distanceToNextMeters.toInt()} m"
        } else {
            "%.1f km".format(Locale.US, current.distanceToNextMeters / 1000.0)
        }
        val remain = if (current.remainingMeters < 1000) {
            "${current.remainingMeters.toInt()} m"
        } else {
            "%.1f km".format(Locale.US, current.remainingMeters / 1000.0)
        }
        val minutes = (current.remainingSeconds / 60.0).toInt().coerceAtLeast(1)
        val off = if (current.offRoute) " " + getString(R.string.map_route_off) else ""
        return "$distance · ${current.nextInstruction}\n$remain · $minutes min · $name$off"
    }

    private fun stopGuidance() {
        stopListening()
        RouteSession.clear()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopListening() {
        val manager = getSystemService(LocationManager::class.java)
        val update = listener
        if (manager != null && update != null) manager.removeUpdates(update)
        listener = null
    }

    private fun startInForeground(text: String) {
        val notification = builder(text).build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun builder(text: String): NotificationCompat.Builder {
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, NavigationGuidanceService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(DownloadStatusIcons.smallIcon(inProgress = true))
            .setContentTitle(getString(R.string.map_route_notification))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(0, getString(R.string.map_route_cancel), stop)
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.map_route_notification),
            NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "ark_navigation"
        private const val NOTIFICATION_ID = 46
        private const val ACTION_STOP = "com.example.arkmobile.map.NAV_STOP"

        fun start(context: Context) {
            val fine = androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.ACCESS_FINE_LOCATION,
            )
            if (fine != android.content.pm.PackageManager.PERMISSION_GRANTED) return
            val intent = Intent(context, NavigationGuidanceService::class.java)
            androidx.core.content.ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, NavigationGuidanceService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
