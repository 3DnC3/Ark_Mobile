package com.example.arkmobile.library

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.security.MessageDigest

/**
 * Downloads one library file on a foreground service so the transfer continues in the background.
 * The catalog is updated only after the file is complete, size checks pass, and SHA-256 (if provided) is verified.
 */
class LibraryDownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        when (intent?.action) {
            ACTION_CANCEL -> {
                LibraryDownloads.requestCancel()
                startInForeground("Cancelling download")
                if (job?.isActive != true) {
                    LibraryDownloads.publish(DownloadUi(message = "Download cancelled.", failed = true))
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                return START_NOT_STICKY
            }
        }
        val spec = specFrom(intent)
        if (spec == null) {
            startInForeground("Download was not started")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (job?.isActive == true) {
            startInForeground("A download is already running")
            return START_NOT_STICKY
        }
        LibraryDownloads.begin(spec.fileName)
        startInForeground("Starting download of ${spec.fileName}")
        job = scope.launch {
            try {
                runDownload(spec)
            } catch (_: CancellationException) {
                if (LibraryDownloads.ui.value.running) {
                    finishFailure("Download stopped.", deletePartial = null)
                }
            } catch (e: Exception) {
                finishFailure(e.message ?: "Download failed.", deletePartial = null)
            } finally {
                stopForeground(STOP_FOREGROUND_DETACH)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        job?.cancel()
        super.onDestroy()
    }

    private fun runDownload(spec: DownloadSpec) {
        val storage = LibraryStorageManager(this)
        val placed = LibraryPaths.place(storage.libraryDir, spec.category, spec.fileName, spec.extension)
        if ((placed == null) || (!LibraryPaths.isInside(storage.libraryDir, placed.destination))) {
            finishFailure("That file cannot be saved in the library.", deletePartial = null)
            return
        }
        if (!spec.url.startsWith("https://")) {
            finishFailure("The download address is not a secure link.", deletePartial = null)
            return
        }
        if (placed.destination.exists()) {
            val catalog = catalogFile()
            val error = LibraryCatalog.install(
                catalogFile = catalog,
                partial = placed.partial,
                destination = placed.destination,
                entry = catalogEntry(spec, placed, placed.destination.length()),
            )
            if (error != null) finishFailure(error, deletePartial = placed.partial) else {
                publishSaved(placed.fileName, placed.destination.length())
            }
            return
        }
        val result = try {
            ArchiveTransfer.download(
                url = spec.url,
                partial = placed.partial,
                expectedBytes = spec.expectedBytes.takeIf { it > 0L },
                extension = spec.extension,
                onProgress = { written, total ->
                    val message = progressMessage(spec.fileName, written, total)
                    LibraryDownloads.publish(
                        DownloadUi(
                            running = true,
                            title = spec.fileName,
                            written = written,
                            total = total,
                            message = message,
                        ),
                    )
                    startInForeground(message)
                },
            ) { LibraryDownloads.cancelRequested }
        } catch (_: CancellationException) {
            if (LibraryDownloads.cancelRequested) placed.partial.delete()
            finishFailure(
                if (LibraryDownloads.cancelRequested) "Download cancelled." else "Download stopped.",
                deletePartial = null,
            )
            return
        }
        when (result) {
            is TransferResult.Success -> {
                if (spec.sha256Url.isNotBlank()) {
                    val expectedHash = KiwixCatalog.fetchSha256Checksum(spec.sha256Url)
                    if (expectedHash != null) {
                        val actualHash = calculateSha256(placed.partial)
                        if (!actualHash.equals(expectedHash, ignoreCase = true)) {
                            finishFailure("SHA-256 checksum verification failed.", deletePartial = placed.partial)
                            return
                        }
                    }
                }

                val error = LibraryCatalog.install(
                    catalogFile = catalogFile(),
                    partial = placed.partial,
                    destination = placed.destination,
                    entry = catalogEntry(spec, placed, result.bytes),
                )
                if (error != null) finishFailure(error, deletePartial = null) else publishSaved(placed.fileName, result.bytes)
            }
            is TransferResult.Failure -> {
                if (!result.resumable) placed.partial.delete()
                val message = if (result.resumable && placed.partial.length() > 0L) {
                    "${result.message} Tap Download again to resume."
                } else {
                    result.message
                }
                finishFailure(message, deletePartial = null)
            }
        }
    }

    private fun calculateSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count <= 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { String.format("%02x", it) }
    }

    private fun catalogFile(): File = File(LibraryStorageManager(this).libraryDir, "04_CATALOG/library_catalog.json")

    private fun catalogEntry(spec: DownloadSpec, placed: LibraryPaths.Placed, bytes: Long) = CatalogEntry(
        id = spec.identifier,
        filename = placed.fileName,
        relativePath = placed.relativePath,
        extension = placed.extension,
        sizeBytes = bytes,
        sizeGB = LibraryCatalog.sizeGb(bytes),
        category = spec.category,
        downloadUrl = spec.url,
    )

    private fun publishSaved(fileName: String, bytes: Long) {
        val message = "Saved $fileName"
        LibraryDownloads.publish(
            DownloadUi(
                running = false,
                title = fileName,
                written = bytes,
                total = bytes,
                message = message,
                succeeded = true,
            ),
        )
        notifyDone(message)
    }

    private fun finishFailure(message: String, deletePartial: File?) {
        deletePartial?.delete()
        LibraryDownloads.publish(
            DownloadUi(running = false, message = message, failed = true, title = LibraryDownloads.ui.value.title),
        )
        notifyDone(message)
    }

    private fun progressMessage(name: String, written: Long, total: Long): String {
        return if (total > 0L) {
            "$name  ${formatBytes(written)} of ${formatBytes(total)}"
        } else {
            "$name  ${formatBytes(written)}"
        }
    }

    private fun startInForeground(text: String) {
        val notification = baseNotification(text).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun notifyDone(text: String) {
        val notification = baseNotification(text).setOngoing(false).build()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    private fun baseNotification(text: String): NotificationCompat.Builder {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.download_notification_title))
            .setContentText(text)
            .setOnlyAlertOnce(true)
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.download_notification_channel),
            NotificationManager.IMPORTANCE_LOW,
        )
        manager?.createNotificationChannel(channel)
    }

    private fun specFrom(intent: Intent?): DownloadSpec? {
        if (intent == null) return null
        val identifier = intent.getStringExtra(EXTRA_IDENTIFIER).orEmpty()
        val fileName = intent.getStringExtra(EXTRA_FILENAME).orEmpty()
        val extension = intent.getStringExtra(EXTRA_EXTENSION).orEmpty()
        val category = intent.getStringExtra(EXTRA_CATEGORY).orEmpty()
        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
        val sha256Url = intent.getStringExtra(EXTRA_SHA256_URL).orEmpty()
        if (!isValidIdentifier(identifier) || url.isBlank() || fileName.isBlank()) return null
        return DownloadSpec(
            identifier = identifier,
            fileName = fileName,
            extension = extension,
            category = category,
            url = url,
            expectedBytes = intent.getLongExtra(EXTRA_SIZE, -1L),
            sha256Url = sha256Url,
        )
    }

    private fun isValidIdentifier(value: String): Boolean {
        return value.isNotBlank() && value.all { it.isLetterOrDigit() || it in "-_." }
    }

    data class DownloadSpec(
        val identifier: String,
        val fileName: String,
        val extension: String,
        val category: String,
        val url: String,
        val expectedBytes: Long,
        val sha256Url: String = "",
    )

    companion object {
        private const val CHANNEL_ID = "ark_library_download"
        private const val NOTIFICATION_ID = 43
        private const val ACTION_CANCEL = "com.example.arkmobile.library.CANCEL"
        private const val EXTRA_IDENTIFIER = "identifier"
        private const val EXTRA_FILENAME = "filename"
        private const val EXTRA_EXTENSION = "extension"
        private const val EXTRA_CATEGORY = "category"
        private const val EXTRA_URL = "url"
        private const val EXTRA_SIZE = "size"
        private const val EXTRA_SHA256_URL = "sha256_url"

        fun start(
            context: Context,
            identifier: String,
            fileName: String,
            extension: String,
            category: String,
            url: String,
            expectedBytes: Long,
            sha256Url: String = "",
        ) {
            val intent = Intent(context, LibraryDownloadService::class.java)
                .putExtra(EXTRA_IDENTIFIER, identifier)
                .putExtra(EXTRA_FILENAME, fileName)
                .putExtra(EXTRA_EXTENSION, extension)
                .putExtra(EXTRA_CATEGORY, category)
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_SIZE, expectedBytes)
                .putExtra(EXTRA_SHA256_URL, sha256Url)
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancel(context: Context) {
            val intent = Intent(context, LibraryDownloadService::class.java).setAction(ACTION_CANCEL)
            ContextCompat.startForegroundService(context, intent)
        }

        fun formatBytes(bytes: Long): String {
            val value = bytes.coerceAtLeast(0L).toDouble()
            val units = arrayOf("B", "KB", "MB", "GB", "TB")
            var size = value
            var unit = 0
            while (size >= 1024.0 && unit < units.lastIndex) {
                size /= 1024.0
                unit += 1
            }
            return if (unit == 0) "${bytes.coerceAtLeast(0L)} B" else String.format(java.util.Locale.US, "%.1f %s", size, units[unit])
        }
    }
}
