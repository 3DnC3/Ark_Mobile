package com.example.arkmobile.map

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import timber.log.Timber
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.R
import com.example.arkmobile.library.DownloadStatusIcons
import com.example.arkmobile.library.LibraryDownloadService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

sealed class ProtomapsDownloadState {
    data object Idle : ProtomapsDownloadState()
    data class Running(val name: String, val stage: String, val written: Long, val total: Long) : ProtomapsDownloadState()
    data class Ready(val file: File, val token: Long) : ProtomapsDownloadState()
    data class Failed(val message: String, val token: Long) : ProtomapsDownloadState()
}

object ProtomapsDownloads {
    private val states = MutableStateFlow<ProtomapsDownloadState>(ProtomapsDownloadState.Idle)
    val state: StateFlow<ProtomapsDownloadState> = states
    private var token = 0L

    fun publish(next: ProtomapsDownloadState) {
        states.value = next
    }

    fun ready(file: File) {
        token += 1
        states.value = ProtomapsDownloadState.Ready(file, token)
    }

    fun failed(message: String) {
        token += 1
        states.value = ProtomapsDownloadState.Failed(message, token)
    }
}

object ProtomapsFiles {
    private val NAME = Regex("protomaps-[a-z0-9-]+\\.pmtiles")

    fun fileName(regionId: String): String {
        val name = "protomaps-${regionId.lowercase(Locale.US)}.pmtiles"
        if (!name.matches(NAME)) error("This region cannot be saved.")
        return name
    }

    fun destination(context: Context, regionId: String): File {
        return File(LibraryStorageManager(context).mapsDir, fileName(regionId))
    }
}

/**
 * Foreground download of one Protomaps state extract. The planet archive is
 * not saved. A finished file is one .pmtiles in the maps folder.
 */
class ProtomapsDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var cancelRequested = false
    @Volatile private var completionPosted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        if (intent?.action == ACTION_CANCEL) {
            cancelRequested = true
            job?.cancel()
            startInForeground("Stopping the map download")
            if (job?.isActive != true) stopSelf()
            return START_NOT_STICKY
        }
        val regionId = intent?.getStringExtra(EXTRA_REGION).orEmpty()
        val title = intent?.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { regionId }
        val west = intent?.getDoubleExtra(EXTRA_WEST, Double.NaN) ?: Double.NaN
        val south = intent?.getDoubleExtra(EXTRA_SOUTH, Double.NaN) ?: Double.NaN
        val east = intent?.getDoubleExtra(EXTRA_EAST, Double.NaN) ?: Double.NaN
        val north = intent?.getDoubleExtra(EXTRA_NORTH, Double.NaN) ?: Double.NaN
        val fileName = runCatching { ProtomapsFiles.fileName(regionId) }.getOrNull()
        if ((fileName == null) || (!boundsOk(west, south, east, north))) {
            startInForeground("The map download was not started")
            ProtomapsDownloads.failed("The map download was not started.")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (job?.isActive == true) {
            startInForeground("A map download is already running")
            return START_NOT_STICKY
        }
        cancelRequested = false
        startInForeground("Starting $title")
        job = scope.launch {
            try {
                runDownload(fileName, title, LonLatBounds(west, south, east, north))
            } catch (_: CancellationException) {
                ProtomapsDownloads.failed("The map download was stopped.")
            } finally {
                // DETACH would leave the animated download arrow in the status bar.
                if (!completionPosted) stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        cancelRequested = true
        job?.cancel()
        super.onDestroy()
    }

    private fun runDownload(fileName: String, title: String, bounds: LonLatBounds) {
        val maps = LibraryStorageManager(this).mapsDir
        val destination = File(maps, fileName)
        if (destination.isFile && destination.length() > PmTiles.HEADER_BYTES) {
            ProtomapsDownloads.ready(destination)
            notifyDone("$title is already on this phone")
            return
        }
        val url = try {
            ProtomapsTransfer.latestArchiveUrl()
        } catch (error: Exception) {
            Timber.tag(TAG).w(error, "Map download failed before the tiles started")
            ProtomapsDownloads.failed(error.message ?: "Could not reach Protomaps.")
            notifyDone(error.message ?: "Could not reach Protomaps")
            return
        }
        val saved = try {
            ProtomapsTransfer.extract(
                url = url,
                bounds = bounds,
                destination = destination,
                cancelled = { cancelRequested },
            ) { stage, written, total ->
                    ProtomapsDownloads.publish(ProtomapsDownloadState.Running(title, stage, written, total))
                    val text = if (total > 0L) {
                        "$title · $stage · ${LibraryDownloadService.formatBytes(written)} of ${LibraryDownloadService.formatBytes(total)}"
                    } else {
                        "$title · $stage"
                    }
                    update(text)
            }
            destination
        } catch (error: Exception) {
            Timber.tag(TAG).w(error, "Map download failed")
            File(maps, "$fileName.partial").delete()
            if (cancelRequested) {
                // Explicit cancel abandons the download, including its resume cache.
                File(maps, "$fileName.tiles").delete()
                File(maps, "$fileName.tiles.manifest.json").delete()
            }
            // Otherwise the .tiles cache + manifest stay in place so a later
            // tap on Download resumes instead of starting over.
            if (destination.length() <= PmTiles.HEADER_BYTES) destination.delete()
            val baseMessage = error.message ?: "The map download failed."
            val message = if (!cancelRequested && ProtomapsTransfer.resumableWritten(destination) > 0L) {
                "$baseMessage Tap download again to resume."
            } else {
                baseMessage
            }
            ProtomapsDownloads.failed(message)
            notifyDone(message)
            return
        }
        ProtomapsDownloads.ready(saved)
        notifyDone("$title is ready")
    }

    private fun startInForeground(text: String) {
        val notification = builder(text)
            .setSmallIcon(DownloadStatusIcons.smallIcon(inProgress = true))
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun update(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, builder(text).setOngoing(true).build())
    }

    private fun notifyDone(text: String) {
        val notification = builder(text)
            .setSmallIcon(DownloadStatusIcons.smallIcon(inProgress = false))
            .setOngoing(false)
            .setProgress(0, 0, false)
            .setAutoCancel(true)
            .build()
        // Remove the foreground notification before posting the static icon.
        // Otherwise the status bar keeps the animated download arrow.
        stopForeground(STOP_FOREGROUND_REMOVE)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
        completionPosted = true
    }

    private fun builder(text: String): NotificationCompat.Builder {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(DownloadStatusIcons.smallIcon(inProgress = true))
            .setContentTitle(getString(R.string.map_download_notification))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOnlyAlertOnce(true)
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.map_download_notification),
            NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    companion object {
        private const val TAG = "Protomaps"
        private const val CHANNEL_ID = "ark_protomaps_map"
        private const val NOTIFICATION_ID = 45
        private const val ACTION_CANCEL = "com.example.arkmobile.map.PROTOMAPS_CANCEL"
        private const val EXTRA_REGION = "region"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_WEST = "west"
        private const val EXTRA_SOUTH = "south"
        private const val EXTRA_EAST = "east"
        private const val EXTRA_NORTH = "north"

        fun start(context: Context, region: MapRegion) {
            // BoundingBoxData components are (minLatitude, maxLatitude, minLongitude,
            // maxLongitude); map them to LonLatBounds order explicitly.
            val west = region.bounds.minLongitude
            val south = region.bounds.minLatitude
            val east = region.bounds.maxLongitude
            val north = region.bounds.maxLatitude
            val intent = Intent(context, ProtomapsDownloadService::class.java)
                .putExtra(EXTRA_REGION, region.id)
                .putExtra(EXTRA_TITLE, region.name)
                .putExtra(EXTRA_WEST, west)
                .putExtra(EXTRA_SOUTH, south)
                .putExtra(EXTRA_EAST, east)
                .putExtra(EXTRA_NORTH, north)
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancel(context: Context) {
            val intent = Intent(context, ProtomapsDownloadService::class.java).setAction(ACTION_CANCEL)
            ContextCompat.startForegroundService(context, intent)
        }

        private fun boundsOk(west: Double, south: Double, east: Double, north: Double): Boolean {
            return west.isFinite() && south.isFinite() && east.isFinite() && north.isFinite() &&
                west < east && south < north &&
                west >= -180.0 && east <= 180.0 && south >= -85.0 && north <= 85.0
        }
    }
}
