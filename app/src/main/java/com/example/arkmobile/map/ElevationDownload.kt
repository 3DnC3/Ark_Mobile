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
import androidx.core.app.NotificationCompat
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
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

sealed class ElevationDownloadState {
    data object Idle : ElevationDownloadState()
    data class Running(val name: String, val written: Long, val total: Long) : ElevationDownloadState()
    data class Ready(val token: Long) : ElevationDownloadState()
    data class Failed(val message: String, val token: Long) : ElevationDownloadState()
}

object ElevationDownloads {
    private val states = MutableStateFlow<ElevationDownloadState>(ElevationDownloadState.Idle)
    val state: StateFlow<ElevationDownloadState> = states
    private var token = 0L

    fun publish(next: ElevationDownloadState) {
        states.value = next
    }

    fun ready() {
        token += 1
        states.value = ElevationDownloadState.Ready(token)
    }

    fun failed(message: String) {
        token += 1
        states.value = ElevationDownloadState.Failed(message, token)
    }
}

internal object ElevationTransfer {
    data class Remote(val bytes: Long?, val etag: String?)

    fun head(url: String): Remote {
        val connection = open(url, "HEAD")
        return try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) return Remote(null, null)
            val length = connection.contentLengthLong
            Remote(if (length > 0L) length else null, connection.getHeaderField("ETag"))
        } finally {
            connection.disconnect()
        }
    }

    fun download(
        url: String,
        target: File,
        expectedBytes: Long,
        etag: String?,
        cancelled: () -> Boolean,
        onProgress: (Long) -> Unit,
    ) {
        if (expectedBytes <= 0L) error("Download size: unavailable. The download cannot start.")
        if (target.isFile && target.length() == expectedBytes && ElevationFiles.gzipIsHgt(target)) {
            onProgress(expectedBytes)
            return
        }
        val partial = File(target.parentFile, target.name + ".partial")
        var start = if (partial.isFile) partial.length() else 0L
        if (start < 0L || start >= expectedBytes) {
            partial.delete()
            start = 0L
        }
        val connection = open(url, "GET")
        if (start > 0L) connection.setRequestProperty("Range", "bytes=$start-")
        try {
            val code = connection.responseCode
            val appending = code == HttpURLConnection.HTTP_PARTIAL && start > 0L
            if (!appending && code != HttpURLConnection.HTTP_OK) error("The elevation server returned $code.")
            if (!appending) {
                if (partial.exists()) partial.delete()
                start = 0L
            }
            FileOutputStream(partial, appending).use { output ->
                connection.inputStream.use { input ->
                    val buffer = ByteArray(16_384)
                    var written = start
                    while (true) {
                        if (cancelled()) error("The elevation download was stopped.")
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read
                        onProgress(written)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        if (partial.length() != expectedBytes) {
            error("The download is ${partial.length()} bytes, not $expectedBytes. It was not installed.")
        }
        if (Skadi.etagIsMd5(etag)) {
            val expected = etag!!.trim().trim('"')
            val actual = ElevationFiles.md5(partial)
            if (!actual.equals(expected, ignoreCase = true)) {
                partial.delete()
                error("The elevation checksum did not match. The file was not installed.")
            }
        }
        if (!ElevationFiles.gzipIsHgt(partial)) {
            partial.delete()
            error("The elevation tile is not a valid height file. It was not installed.")
        }
        commit(partial, target)
        onProgress(expectedBytes)
    }

    private fun commit(incoming: File, target: File) {
        val staged = File(target.parentFile, target.name + ".new")
        if (staged.exists()) staged.delete()
        if (!incoming.renameTo(staged)) error("The elevation tile could not be staged.")
        if (!target.exists()) {
            if (!staged.renameTo(target)) error("The elevation tile could not be saved.")
            return
        }
        val backup = File(target.parentFile, target.name + ".previous")
        if (backup.exists()) backup.delete()
        if (!target.renameTo(backup)) {
            staged.delete()
            error("The previous elevation tile could not be moved aside, so the update was discarded.")
        }
        if (!staged.renameTo(target)) {
            backup.renameTo(target)
            error("The new elevation tile did not replace the old one. The previous file is still in place.")
        }
        backup.delete()
    }

    private fun open(url: String, method: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.instanceFollowRedirects = true
        connection.connectTimeout = 20_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("Accept-Encoding", "identity")
        connection.setRequestProperty("User-Agent", "ArkMobile")
        return connection
    }
}

class ElevationDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var cancelRequested = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        if (intent?.action == ACTION_CANCEL) {
            cancelRequested = true
            job?.cancel()
            startInForeground(getString(R.string.map_elevation_stopping))
            if (job?.isActive != true) stopSelf()
            return START_NOT_STICKY
        }
        if (job?.isActive == true) return START_NOT_STICKY
        startInForeground(getString(R.string.map_elevation_starting))
        job = scope.launch {
            try {
                runDownloads()
                ElevationDownloads.ready()
                notifyDone(getString(R.string.map_elevation_ready))
            } catch (_: CancellationException) {
                ElevationDownloads.failed(getString(R.string.map_elevation_stopped))
                notifyDone(getString(R.string.map_elevation_stopped))
            } catch (error: Exception) {
                val message = error.message ?: getString(R.string.map_elevation_failed)
                ElevationDownloads.failed(message)
                notifyDone(message)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        cancelRequested = true
        job?.cancel()
        super.onDestroy()
    }

    private fun runDownloads() {
        val directory = ElevationFiles.directory(this)
        val precheck = com.example.arkmobile.storage.DownloadPrecheck.checkDownloadAllowed(
            context = this,
            requiredBytes = 10_000_000L,
            targetDir = directory,
        )
        if (!precheck.allowed) {
            error(precheck.failureReason ?: "Elevation download blocked by preferences.")
        }
        val plan = File(directory, "pending-plan.txt")
        val jobs = plan.readLines().mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size < 3) null else parts
        }
        if (jobs.isEmpty()) error("Download size: unavailable. The download cannot start.")
        val kept = ElevationFiles.records(directory).associateBy { it.name }.toMutableMap()
        jobs.forEachIndexed { index, parts ->
            if (cancelRequested) error("The elevation download was stopped.")
            val name = parts[0]
            val url = parts[1]
            val expected = parts[2].toLongOrNull() ?: error("Download size: unavailable. The download cannot start.")
            val etag = parts.getOrNull(3).orEmpty()
            val target = ElevationFiles.fileFor(directory, name)
            ElevationTransfer.download(url, target, expected, etag.ifBlank { null }, { cancelRequested }) { written ->
                ElevationDownloads.publish(ElevationDownloadState.Running(name, written, expected))
                update("${index + 1}/${jobs.size} $name · ${LibraryDownloadService.formatBytes(written)} of ${LibraryDownloadService.formatBytes(expected)}")
            }
            kept[name] = ElevationTileRecord(name, expected, etag, LocalDate.now().toString(), url)
            ElevationFiles.writeRecords(directory, kept.values.sortedBy { it.name })
        }
        if (plan.exists()) plan.delete()
    }

    private fun startInForeground(text: String) {
        val notification = builder(text).build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun update(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, builder(text).build())
    }

    private fun notifyDone(text: String) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        val notification = builder(text).setOngoing(false).setAutoCancel(true).build()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    private fun builder(text: String): NotificationCompat.Builder {
        val stop = PendingIntent.getService(
            this,
            2,
            Intent(this, ElevationDownloadService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(DownloadStatusIcons.smallIcon(inProgress = true))
            .setContentTitle(getString(R.string.map_elevation_notification))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(0, getString(R.string.map_download_stop), stop)
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.map_elevation_notification),
            NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "ark_elevation"
        private const val NOTIFICATION_ID = 47
        private const val ACTION_CANCEL = "com.example.arkmobile.map.ELEVATION_CANCEL"

        fun start(context: Context) {
            val intent = Intent(context, ElevationDownloadService::class.java)
            androidx.core.content.ContextCompat.startForegroundService(context, intent)
        }
    }
}
