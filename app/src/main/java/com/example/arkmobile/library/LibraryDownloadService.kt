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
import com.example.arkmobile.DocumentSidecarPaths
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.R
import com.example.arkmobile.storage.StorageCapacity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
    @Volatile private var completionPosted = false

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
                    stopSelf(startId)
                }
                return START_NOT_STICKY
            }
        }
        val spec = specFrom(intent)
        if (spec == null) {
            startInForeground("Download was not started")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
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
                val message = if (DownloadErrors.isTransport(e)) {
                    DownloadErrors.explain(spec.fileName, spec.url, e).message
                } else {
                    e.message ?: "Download failed."
                }
                finishFailure(message, deletePartial = null)
            } finally {
                // DETACH would leave the animated download arrow in the status bar.
                if (!completionPosted) stopForeground(STOP_FOREGROUND_REMOVE)
                // Only stop for the start this download belongs to; a newer
                // onStartCommand (e.g. cancel) must keep the service alive.
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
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
        val precheck = com.example.arkmobile.storage.DownloadPrecheck.checkDownloadAllowed(
            context = this,
            requiredBytes = spec.expectedBytes,
            targetDir = storage.libraryDir,
        )
        if (!precheck.allowed) {
            finishFailure(precheck.failureReason ?: "Download blocked by download preferences.", deletePartial = null)
            return
        }
        val isTierDownload = spec.queueTier.isNotBlank() || spec.replacePrefix.isNotBlank() ||
            spec.checkedDownload
        if (isTierDownload) {
            WikipediaDownloadQueue.init(queueFile(storage))
            WikipediaDownloadQueue.mark(placed.fileName, WikipediaDownloadQueue.State.DOWNLOADING)
        }
        val replacedFiles = when {
            spec.replacePrefix.isNotBlank() -> replacedPatternFiles(placed, spec.replacePrefix)
            isTierDownload -> replacedTierFiles(storage, placed)
            else -> emptyList()
        }
        var replaceExistingDestination = false
        if (placed.destination.exists()) {
            var proceedToUpdate = false
            if (isTierDownload) {
                // Update check: HEAD the server copy. A size different from
                // the installed file means it was updated upstream, so fall
                // through and replace it (atomically) instead of refusing.
                val headSize = runCatching { KiwixCatalog.headCheck(spec.url) }
                    .getOrNull()?.sizeBytes ?: 0L
                val destSize = placed.destination.length()
                proceedToUpdate = when {
                    headSize > 0L -> headSize != destSize
                    spec.expectedBytes > 0L -> spec.expectedBytes != destSize
                    else -> false
                }
            }
            if (!proceedToUpdate) {
                if (isTierDownload) {
                    val existingBytes = placed.destination.length()
                    val validationError = if (spec.extension.equals("zim", true)) {
                        validateZimFile(placed.destination)
                    } else {
                        null
                    }
                    if (validationError != null) {
                        queueMark(placed.fileName, WikipediaDownloadQueue.State.FAILED, validationError)
                        finishFailure(validationError, deletePartial = placed.partial)
                        return
                    }
                    val replacedError = LibraryCatalog.installReplacing(
                        catalogFile = catalogFile(),
                        partial = placed.partial,
                        destination = placed.destination,
                        entry = catalogEntry(spec, placed, existingBytes),
                        replacedRelativePaths = replacedFiles.map { relativePathOf(storage.libraryDir, it) }.toSet(),
                        replacedFiles = replacedFiles,
                    )
                    if (replacedError != null) {
                        queueMark(placed.fileName, WikipediaDownloadQueue.State.FAILED, replacedError)
                        finishFailure(replacedError, deletePartial = null)
                    } else {
                        queueMark(placed.fileName, WikipediaDownloadQueue.State.INSTALLED)
                        WikipediaDownloadQueue.clearInstalledExcept(placed.fileName)
                        publishSaved(placed.destination, existingBytes)
                    }
                    return
                }
                val catalog = catalogFile()
                val error = LibraryCatalog.install(
                    catalogFile = catalog,
                    partial = placed.partial,
                    destination = placed.destination,
                    entry = catalogEntry(spec, placed, placed.destination.length()),
                )
                if (error != null) finishFailure(error, deletePartial = placed.partial) else {
                    publishSaved(placed.destination, placed.destination.length())
                }
                return
            }
            replaceExistingDestination = true
        }
        var effectiveExpected = spec.expectedBytes
        if (isTierDownload) {
            val head = try {
                KiwixCatalog.headCheck(spec.url)
            } catch (e: Exception) {
                val message = if (DownloadErrors.isTransport(e)) {
                    DownloadErrors.explain(spec.fileName, spec.url, e).message
                } else {
                    e.message ?: "The download source could not be reached."
                }
                queueMark(placed.fileName, WikipediaDownloadQueue.State.FAILED, message)
                finishFailure(message, deletePartial = null)
                return
            }
            // The HEAD size is the latest available size and wins over the
            // catalog length (the live OPDS length for this archive is
            // 464 bytes larger than what the mirrors actually serve).
            // Integrity is still gated afterwards by SHA-256 + libzim.
            if (head.sizeBytes > 0L) effectiveExpected = head.sizeBytes
            val capacity = StorageCapacity.forDirectory(storage.libraryDir)
            val partialBytes = placed.partial.takeIf { it.isFile }?.length() ?: 0L
            val requiredNow = StorageCapacity.requiredNow(effectiveExpected, partialBytes)
            if (capacity == null || !capacity.canFit(requiredNow)) {
                val message = if (capacity?.belowReserve == true) {
                    "Download blocked: less than the mandatory 5% free-storage reserve is available on this volume."
                } else {
                    "Download blocked: it would use storage covered by the mandatory 5% free-space reserve."
                }
                queueMark(placed.fileName, WikipediaDownloadQueue.State.FAILED, message)
                finishFailure(message, deletePartial = null)
                return
            }
            WikipediaDownloadQueue.mark(placed.fileName, WikipediaDownloadQueue.State.DOWNLOADING)
        } else if (spec.url.contains("download.kiwix.org")) {
            // Generic Kiwix downloads: OPDS lengths can be slightly off the
            // bytes the mirrors serve, so let a successful HEAD size win.
            runCatching { KiwixCatalog.headCheck(spec.url) }
                .getOrNull()
                ?.takeIf { it.sizeBytes > 0L }
                ?.let { effectiveExpected = it.sizeBytes }
        }
        val result = try {
            ArchiveTransfer.download(
                url = spec.url,
                partial = placed.partial,
                // Only exact metadata is enforced. Catalogs that publish a
                // rounded display label pass 0, so the HTTP length governs.
                expectedBytes = effectiveExpected.takeIf { it > 0L },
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
                sourceName = spec.fileName,
            ) { LibraryDownloads.cancelRequested }
        } catch (_: CancellationException) {
            val tierCancelled = isTierDownload
            // A cancelled Wikipedia download keeps its partial for resume;
            // generic downloads keep their previous cancel-deletes behaviour.
            if (LibraryDownloads.cancelRequested && !tierCancelled) placed.partial.delete()
            val message = if (LibraryDownloads.cancelRequested) {
                if (tierCancelled) "Download cancelled. The partial file was kept — tap Download to resume."
                else "Download cancelled."
            } else {
                "Download stopped."
            }
            if (isTierDownload) queueMark(placed.fileName, WikipediaDownloadQueue.State.FAILED, message)
            finishFailure(message, deletePartial = null)
            return
        }
        when (result) {
            is TransferResult.Success -> {
                if (isTierDownload) {
                    WikipediaDownloadQueue.mark(placed.fileName, WikipediaDownloadQueue.State.VERIFYING)
                }
                if (spec.sha256Url.isNotBlank()) {
                    val expectedHash = KiwixCatalog.fetchSha256Checksum(spec.sha256Url)
                    if (isTierDownload && expectedHash == null) {
                        val message = "The SHA-256 checksum could not be fetched, so the archive was not installed."
                        queueMark(placed.fileName, WikipediaDownloadQueue.State.FAILED, message)
                        finishFailure(message, deletePartial = placed.partial)
                        return
                    }
                    if (expectedHash != null) {
                        val actualHash = calculateSha256(placed.partial)
                        if (!actualHash.equals(expectedHash, ignoreCase = true)) {
                            if (isTierDownload) {
                                queueMark(placed.fileName, WikipediaDownloadQueue.State.FAILED, "SHA-256 checksum verification failed.")
                            }
                            finishFailure("SHA-256 checksum verification failed.", deletePartial = placed.partial)
                            return
                        }
                    }
                }
                if ((isTierDownload || spec.validateZim) && spec.extension.equals("zim", true)) {
                    val validationError = validateZimFile(placed.partial)
                    if (validationError != null) {
                        if (isTierDownload) queueMark(placed.fileName, WikipediaDownloadQueue.State.FAILED, validationError)
                        finishFailure(validationError, deletePartial = placed.partial)
                        return
                    }
                }

                if (isTierDownload) {
                    val error = LibraryCatalog.installReplacing(
                        catalogFile = catalogFile(),
                        partial = placed.partial,
                        destination = placed.destination,
                        entry = catalogEntry(spec, placed, result.bytes),
                        replacedRelativePaths = replacedFiles.map { relativePathOf(storage.libraryDir, it) }.toSet(),
                        replacedFiles = replacedFiles,
                        replaceDestination = replaceExistingDestination,
                    )
                    if (error != null) {
                        queueMark(placed.fileName, WikipediaDownloadQueue.State.FAILED, error)
                        finishFailure(error, deletePartial = null)
                    } else {
                        queueMark(placed.fileName, WikipediaDownloadQueue.State.INSTALLED)
                        WikipediaDownloadQueue.clearInstalledExcept(placed.fileName)
                        publishSaved(placed.destination, result.bytes)
                    }
                } else {
                    val error = LibraryCatalog.install(
                        catalogFile = catalogFile(),
                        partial = placed.partial,
                        destination = placed.destination,
                        entry = catalogEntry(spec, placed, result.bytes),
                    )
                    if (error != null) finishFailure(error, deletePartial = null) else publishSaved(placed.destination, result.bytes)
                }
            }
            is TransferResult.Failure -> {
                val kept = placed.partial.isFile && placed.partial.length() > 0L
                if (result.certificateFailure) {
                    if (!kept) placed.partial.delete()
                } else if (!result.resumable) {
                    placed.partial.delete()
                }
                val stillKept = placed.partial.isFile && placed.partial.length() > 0L
                val message = when {
                    result.certificateFailure && stillKept ->
                        "${result.message} The unfinished copy was kept and was not added to the library."
                    !result.certificateFailure && result.resumable && stillKept ->
                        "${result.message} Tap Download again to resume."
                    else -> result.message
                }
                if (isTierDownload) queueMark(placed.fileName, WikipediaDownloadQueue.State.FAILED, message)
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

    private fun queueFile(storage: LibraryStorageManager): File =
        File(storage.libraryDir, "04_CATALOG/wikipedia_downloads.json")

    private fun queueMark(fileName: String, state: WikipediaDownloadQueue.State, error: String = "") {
        WikipediaDownloadQueue.mark(fileName, state, error)
    }

    /** Opens the archive with libzim; null when readable, else the diagnostic. */
    private fun validateZimFile(file: File): String? = try {
        ZimArchive.validate(applicationContext, file)
        null
    } catch (e: Exception) {
        "The archive could not be opened as a valid ZIM: ${e.message ?: file.name}"
    } catch (e: LinkageError) {
        "The archive could not be opened as a valid ZIM: ${e.message ?: file.name}"
    }

    /** Other installed editions of a curated pattern in the destination folder. */
    private fun replacedPatternFiles(placed: LibraryPaths.Placed, prefix: String): List<File> {
        val dir = placed.destination.parentFile ?: return emptyList()
        val destinationCanonical = placed.destination.canonicalFile
        return dir.listFiles().orEmpty()
            .filter {
                it.isFile && it.name.startsWith(prefix, ignoreCase = true) &&
                    it.canonicalFile != destinationCanonical
            }
            .sortedBy { it.name.lowercase() }
    }

    /** Other installed Wikipedia tier archives in the destination folder. */
    private fun replacedTierFiles(storage: LibraryStorageManager, placed: LibraryPaths.Placed): List<File> {
        val dir = placed.destination.parentFile ?: return emptyList()
        val destinationCanonical = placed.destination.canonicalFile
        return dir.listFiles().orEmpty()
            .filter { it.isFile && WikipediaTiers.isTierFile(it.name) && it.canonicalFile != destinationCanonical }
            .sortedBy { it.name.lowercase() }
    }

    private fun relativePathOf(rootDir: File, file: File): String {
        val root = rootDir.canonicalFile
        val target = file.canonicalFile
        return runCatching { root.toPath().relativize(target.toPath()).toString().replace('/', '\\') }
            .getOrElse { file.name }
    }

    private fun extractedSidecar(libraryDir: File, relativePath: String): File? =
        runCatching {
            DocumentIndexRepository(applicationContext, libraryDir).use { repository ->
                val row = repository.findByPath(relativePath) ?: return@use null
                DocumentSidecarPaths.sidecarFile(libraryDir, row.documentId)
                    .takeIf { it.isFile && it.length() > 0L }
            }
        }.getOrNull()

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

    private fun publishSaved(destination: File, bytes: Long) {
        val fileName = destination.name
        val message = "Saved $fileName"
        // Index the downloaded document in the background so AI chat and
        // library search can use it right away (no-op for archives/maps).
        scope.launch {
            runCatching {
                val libraryDir = LibraryStorageManager(applicationContext).libraryDir
                // A tap on Download is user-started. Incomplete, unverified,
                // and ZIM files are not extracted. Chat reads the passages.
                val indexed = IndexCoordinator.indexVerifiedDownload(
                    context = applicationContext,
                    libraryDir = libraryDir,
                    file = destination,
                    expectedBytes = bytes,
                )
                val relative = runCatching {
                    LibraryFileAccess.relativePath(libraryDir, destination)
                }.getOrNull()
                val sidecar = if (indexed && relative != null) extractedSidecar(libraryDir, relative) else null
                val analysis = LibraryAnalysisService.analyzeFile(
                    applicationContext,
                    libraryDir,
                    destination,
                    fileIntoCategory = true,
                    sidecar = sidecar,
                )
                val savedPath = analysis?.relativePath ?: relative
                if (indexed && savedPath != null) {
                    val savedFile = File(libraryDir, savedPath)
                    val current = savedFile.isFile && PassageIndexRepository(applicationContext, libraryDir).use { passages ->
                        passages.isCurrent(savedPath, savedFile.length(), savedFile.lastModified())
                    }
                    if (current) {
                        LibraryAnalysisRepository(applicationContext, libraryDir).use { repository ->
                            repository.markPassagesIndexed(savedPath)
                        }
                    }
                }
                val label = analysis?.let { LibraryPaths.labelFor(it.categoryId) }
                if (label != null) {
                    val filedMessage = "Saved $fileName · $label"
                    LibraryDownloads.publish(
                        DownloadUi(
                            running = false,
                            title = fileName,
                            written = bytes,
                            total = bytes,
                            message = filedMessage,
                            succeeded = true,
                        ),
                    )
                    notifyDone("Filed $fileName in $label")
                }
            }
        }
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
        val notification = baseNotification(text)
            .setSmallIcon(DownloadStatusIcons.smallIcon(inProgress = true))
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun notifyDone(text: String) {
        val notification = baseNotification(text)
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

    private fun baseNotification(text: String): NotificationCompat.Builder {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(DownloadStatusIcons.smallIcon(inProgress = true))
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
        val queueTier = intent.getStringExtra(EXTRA_QUEUE_TIER).orEmpty()
        val replacePrefix = intent.getStringExtra(EXTRA_REPLACE_PREFIX).orEmpty()
        val checkedDownload = intent.getBooleanExtra(EXTRA_CHECKED_DOWNLOAD, false)
        if (!isValidIdentifier(identifier) || url.isBlank() || fileName.isBlank()) return null
        return DownloadSpec(
            identifier = identifier,
            fileName = fileName,
            extension = extension,
            category = category,
            url = url,
            expectedBytes = intent.getLongExtra(EXTRA_SIZE, -1L),
            sha256Url = sha256Url,
            queueTier = queueTier,
            replacePrefix = replacePrefix,
            checkedDownload = checkedDownload,
            validateZim = intent.getBooleanExtra(EXTRA_VALIDATE_ZIM, false),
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
        /** Wikipedia tier key or "curated:<prefix>"; blank for generic downloads. */
        val queueTier: String = "",
        /** When set, older installed files with this filename prefix are replaced. */
        val replacePrefix: String = "",
        /** Checked downloads get HEAD/reserve/update handling without a queue tier. */
        val checkedDownload: Boolean = false,
        val validateZim: Boolean = false,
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
        private const val EXTRA_QUEUE_TIER = "queue_tier"
        private const val EXTRA_REPLACE_PREFIX = "replace_prefix"
        private const val EXTRA_CHECKED_DOWNLOAD = "checked_download"
        private const val EXTRA_VALIDATE_ZIM = "validate_zim"

        fun start(
            context: Context,
            identifier: String,
            fileName: String,
            extension: String,
            category: String,
            url: String,
            expectedBytes: Long,
            sha256Url: String = "",
            queueTier: String = "",
            replacePrefix: String = "",
            checkedDownload: Boolean = false,
            validateZim: Boolean = false,
        ) {
            val intent = Intent(context, LibraryDownloadService::class.java)
                .putExtra(EXTRA_IDENTIFIER, identifier)
                .putExtra(EXTRA_FILENAME, fileName)
                .putExtra(EXTRA_EXTENSION, extension)
                .putExtra(EXTRA_CATEGORY, category)
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_SIZE, expectedBytes)
                .putExtra(EXTRA_SHA256_URL, sha256Url)
                .putExtra(EXTRA_QUEUE_TIER, queueTier)
                .putExtra(EXTRA_REPLACE_PREFIX, replacePrefix)
                .putExtra(EXTRA_CHECKED_DOWNLOAD, checkedDownload)
                .putExtra(EXTRA_VALIDATE_ZIM, validateZim)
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
