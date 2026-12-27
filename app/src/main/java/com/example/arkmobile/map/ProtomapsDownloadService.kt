package com.example.arkmobile.map

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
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
import kotlinx.coroutines.withContext
import com.example.arkmobile.storage.StorageCapacity
import java.io.File
import java.util.ArrayDeque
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

    fun isInstalled(file: File): Boolean = file.isFile && file.length() > PmTiles.HEADER_BYTES

    /** A regional basemap. The survival sidecar ends in .pois.pmtiles and is not one. */
    fun isBasemap(file: File): Boolean = isInstalled(file) && file.name.matches(NAME)

    fun sidecars(destination: File): List<File> {
        val parent = destination.parentFile
        val name = destination.name
        return listOf(
            File(parent, "$name.partial"),
            File(parent, "$name.tiles"),
            File(parent, "$name.tiles.manifest.json"),
            File(parent, "$name.new"),
            File(parent, "$name.previous"),
            File(parent, "$name.roads.db"),
            File(parent, "$name.roads.db.building"),
            SurvivalPois.sidecar(destination),
            SurvivalPois.building(destination),
        )
    }

    fun deleteSidecars(destination: File) {
        sidecars(destination).forEach { it.delete() }
    }
}

/**
 * Foreground download of one Protomaps state extract. The planet archive is
 * not saved. A finished file is one .pmtiles in the maps folder.
 */
class ProtomapsDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = ArrayDeque<Pending>()
    private var job: Job? = null
    private var activeFile: String? = null
    @Volatile private var cancelRequested = false
    @Volatile private var completionPosted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        if (intent?.action == ACTION_CANCEL) {
            cancelRequested = true
            queue.clear()
            job?.cancel()
            startInForeground("Stopping the map download")
            if (job?.isActive != true) stopSelf()
            return START_NOT_STICKY
        }
        val pending = pendingFrom(intent)
        if (pending == null) {
            startInForeground("The map download was not started")
            ProtomapsDownloads.failed("The map download was not started.")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (job?.isActive == true) {
            if (activeFile != pending.fileName && queue.none { it.fileName == pending.fileName }) {
                queue.addLast(pending)
            }
            return START_NOT_STICKY
        }
        begin(pending)
        return START_NOT_STICKY
    }

    private fun begin(pending: Pending) {
        cancelRequested = false
        completionPosted = false
        activeFile = pending.fileName
        startInForeground("Starting ${pending.title}")
        job = scope.launch {
            try {
                runDownload(pending)
            } catch (_: CancellationException) {
                ProtomapsDownloads.failed("The map download was stopped.")
            } finally {
                withContext(Dispatchers.Main) { onJobFinished() }
            }
        }
    }

    private fun onJobFinished() {
        if (cancelRequested) queue.clear()
        val next = if (cancelRequested) null else queue.pollFirst()
        if (next == null) {
            activeFile = null
            if (!completionPosted) stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else {
            begin(next)
        }
    }

    private fun pendingFrom(intent: Intent?): Pending? {
        val regionId = intent?.getStringExtra(EXTRA_REGION).orEmpty()
        val title = intent?.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { regionId }
        val west = intent?.getDoubleExtra(EXTRA_WEST, Double.NaN) ?: Double.NaN
        val south = intent?.getDoubleExtra(EXTRA_SOUTH, Double.NaN) ?: Double.NaN
        val east = intent?.getDoubleExtra(EXTRA_EAST, Double.NaN) ?: Double.NaN
        val north = intent?.getDoubleExtra(EXTRA_NORTH, Double.NaN) ?: Double.NaN
        val fileName = runCatching { ProtomapsFiles.fileName(regionId) }.getOrNull() ?: return null
        if (!boundsOk(west, south, east, north)) return null
        return Pending(
            fileName = fileName,
            title = title,
            bounds = LonLatBounds(west, south, east, north),
            update = intent?.getBooleanExtra(EXTRA_UPDATE, false) == true,
        )
    }

    override fun onDestroy() {
        cancelRequested = true
        job?.cancel()
        super.onDestroy()
    }

    private fun runDownload(pending: Pending) {
        val maps = LibraryStorageManager(this).mapsDir
        val precheck = com.example.arkmobile.storage.DownloadPrecheck.checkDownloadAllowed(
            context = this,
            requiredBytes = 100_000_000L, // Estimated regional map size
            targetDir = maps,
        )
        if (!precheck.allowed) {
            val msg = precheck.failureReason ?: "Map download blocked by download preferences."
            ProtomapsDownloads.failed(msg)
            notifyDone(msg)
            return
        }
        val finalFile = File(maps, pending.fileName)
        val updating = pending.update && ProtomapsFiles.isInstalled(finalFile)
        val work = if (updating) File(maps, pending.fileName + ".new") else finalFile
        if (!pending.update && ProtomapsFiles.isInstalled(finalFile)) {
            ProtomapsDownloads.ready(finalFile)
            notifyDone("${pending.title} is already on this phone")
            return
        }
        val capacity = StorageCapacity.forDirectory(maps)
        if (capacity == null) {
            ProtomapsDownloads.failed("Free space could not be read.")
            notifyDone("Free space could not be read")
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
        try {
            ProtomapsTransfer.extract(
                url = url,
                bounds = pending.bounds,
                destination = work,
                cancelled = { cancelRequested },
                usableBytes = capacity.usableBytes,
            ) { stage, written, total ->
                ProtomapsDownloads.publish(ProtomapsDownloadState.Running(pending.title, stage, written, total))
                val text = if (total > 0L) {
                    "${pending.title} · $stage · ${LibraryDownloadService.formatBytes(written)} of ${LibraryDownloadService.formatBytes(total)}"
                } else {
                    "${pending.title} · $stage"
                }
                update(text)
            }
            if (updating) commitUpdate(work, finalFile)
        } catch (shortfall: MapStorageShortfall) {
            if (work != finalFile) work.delete()
            val message = getString(
                R.string.map_download_space,
                LibraryDownloadService.formatBytes(shortfall.workingBytes),
                LibraryDownloadService.formatBytes(shortfall.downloadBytes),
                LibraryDownloadService.formatBytes(shortfall.installedBytes),
                LibraryDownloadService.formatBytes(shortfall.usableBytes),
            )
            ProtomapsDownloads.failed(message)
            notifyDone(message)
            return
        } catch (error: Exception) {
            Timber.tag(TAG).w(error, "Map download failed")
            File(maps, work.name + ".partial").delete()
            // The tile cache stays after Stop so the next download of this region can resume.
            if (work != finalFile || work.length() <= PmTiles.HEADER_BYTES) {
                if (work.length() <= PmTiles.HEADER_BYTES) work.delete()
            }
            val baseMessage = error.message ?: "The map download failed."
            val message = if (!cancelRequested && ProtomapsTransfer.resumableWritten(work) > 0L) {
                "$baseMessage Tap download again to resume."
            } else {
                baseMessage
            }
            ProtomapsDownloads.failed(message)
            notifyDone(message)
            return
        }
        if (!cancelRequested) prepareSurvival(pending, finalFile)
        ProtomapsDownloads.ready(finalFile)
        notifyDone("${pending.title} is ready")
    }

    /** The survival file rides along with the state map. A failure leaves the basemap in place. */
    private fun prepareSurvival(pending: Pending, finalFile: File) {
        try {
            update("${pending.title} · Survival places")
            val regions = runCatching { MapRegionCatalog.load(this) }.getOrDefault(emptyList())
            SurvivalPois.build(
                basemap = finalFile,
                regions = regions,
                cancelled = { cancelRequested },
            ) { done, total ->
                if (done == total || done % 50 == 0) {
                    update("${pending.title} · Survival places · $done of $total")
                }
            }
        } catch (error: Exception) {
            Timber.tag(TAG).w(error, "Survival places were not built")
            SurvivalPois.building(finalFile).delete()
        }
    }

    private fun commitUpdate(work: File, finalFile: File) {
        val backup = File(finalFile.parentFile, finalFile.name + ".previous")
        if (backup.exists()) backup.delete()
        if (finalFile.exists() && !finalFile.renameTo(backup)) {
            work.delete()
            error("The previous map could not be moved aside, so the update was discarded.")
        }
        val moved = work.renameTo(finalFile) || run {
            work.copyTo(finalFile, overwrite = true)
            work.delete()
            finalFile.isFile
        }
        if (!moved || finalFile.length() <= PmTiles.HEADER_BYTES) {
            if (backup.isFile) {
                if (finalFile.exists()) finalFile.delete()
                backup.renameTo(finalFile)
            }
            error("The update did not replace the map. The previous file is still in place.")
        }
        backup.delete()
    }

    private fun startInForeground(text: String) {
        val notification = builder(text, cancellable = true)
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
        getSystemService(NotificationManager::class.java).notify(
            NOTIFICATION_ID,
            builder(text, cancellable = true).setOngoing(true).build(),
        )
    }

    private fun notifyDone(text: String) {
        val notification = builder(text, cancellable = false)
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

    private fun builder(text: String, cancellable: Boolean): NotificationCompat.Builder {
        val notice = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(DownloadStatusIcons.smallIcon(inProgress = true))
            .setContentTitle(getString(R.string.map_download_notification))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOnlyAlertOnce(true)
        if (cancellable) {
            val stop = PendingIntent.getService(
                this,
                0,
                Intent(this, ProtomapsDownloadService::class.java).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            notice.addAction(0, getString(R.string.map_download_stop), stop)
        }
        return notice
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
        private const val EXTRA_UPDATE = "update"

        fun start(context: Context, region: MapRegion, update: Boolean = false) {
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
                .putExtra(EXTRA_UPDATE, update)
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancel(context: Context) {
            val intent = Intent(context, ProtomapsDownloadService::class.java).setAction(ACTION_CANCEL)
            ContextCompat.startForegroundService(context, intent)
        }

        private data class Pending(
            val fileName: String,
            val title: String,
            val bounds: LonLatBounds,
            val update: Boolean,
        )

        private fun boundsOk(west: Double, south: Double, east: Double, north: Double): Boolean {
            return west.isFinite() && south.isFinite() && east.isFinite() && north.isFinite() &&
                west < east && south < north &&
                west >= -180.0 && east <= 180.0 && south >= -85.0 && north <= 85.0
        }
    }
}
