package com.example.arkmobile

import android.content.Context
import android.os.SystemClock
import com.example.arkmobile.ai.LiteRtChatCatalog
import com.example.arkmobile.ai.LiteRtModelRegistry
import com.example.arkmobile.ai.LiteRtRegistryEntry
import com.example.arkmobile.pack.FileDigest
import com.example.arkmobile.storage.StorageCapacity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/**
 * Chat-model download owned by the process, not by AI Chat.
 * Leaving the screen does not cancel the transfer. A partial file is kept
 * so the next start resumes it. One download runs at a time. A finished model
 * is recorded only after its size matches the pinned file and, when a
 * checksum is published, after SHA-256 matches.
 */
object ChatModelDownload {

    const val CHECKING_MESSAGE = "Checking the downloaded file…"

    data class Ui(
        val fileName: String = "",
        val running: Boolean = false,
        val percent: Int = 0,
        val writtenBytes: Long = 0L,
        val totalBytes: Long = 0L,
        val message: String = "",
        val failed: Boolean = false,
        val finished: Boolean = false,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui.asStateFlow()
    private var job: Job? = null

    fun isRunning(): Boolean = job?.isActive == true

    /**
     * Starts [model]'s download. Returns false when another model is already
     * downloading or when the file cannot fit. A model that is already verified
     * reports finished without opening a connection.
     */
    fun start(context: Context, model: LiteRtChatCatalog.Model): Boolean {
        if (job?.isActive == true) return _ui.value.fileName == model.fileName
        val app = context.applicationContext
        val modelsDir = LibraryStorageManager(app).modelsDir
        val precheck = com.example.arkmobile.storage.DownloadPrecheck.checkDownloadAllowed(
            context = app,
            requiredBytes = model.exactBytes,
            targetDir = modelsDir,
        )
        if (!precheck.allowed) {
            _ui.value = Ui(fileName = model.fileName, failed = true, message = precheck.failureReason ?: "Download blocked by preferences.")
            return false
        }
        val targetFile = File(modelsDir, model.fileName)
        val partialFile = File(modelsDir, "${model.fileName}.partial")
        if (!modelsDir.exists() && !modelsDir.mkdirs()) {
            _ui.value = Ui(fileName = model.fileName, failed = true, message = "Could not create the model folder.")
            return false
        }
        if (LiteRtModelRegistry.isVerified(modelsDir, model)) {
            remember(modelsDir, model, targetFile.length(), checksum = "")
            _ui.value = Ui(
                fileName = model.fileName,
                finished = true,
                percent = 100,
                writtenBytes = targetFile.length(),
                totalBytes = model.exactBytes,
            )
            return true
        }
        val partialBytes = if (partialFile.isFile) partialFile.length() else 0L
        val needed = StorageCapacity.requiredNow(model.exactBytes, partialBytes)
        val capacity = StorageCapacity.forDirectory(modelsDir)
        if (capacity != null && !capacity.canFit(needed)) {
            _ui.value = Ui(
                fileName = model.fileName,
                failed = true,
                message = "Not enough free storage for ${model.displayName}.",
            )
            return false
        }
        _ui.value = Ui(fileName = model.fileName, running = true, totalBytes = model.exactBytes)
        job = scope.launch {
            var connection: HttpURLConnection? = null
            try {
                var already = if (partialFile.isFile) partialFile.length() else 0L
                if (already > 0L && model.exactBytes > 0L && already > model.exactBytes) {
                    partialFile.delete()
                    already = 0L
                }
                var currentUrl = model.downloadUrl
                var responseCode: Int
                var redirects = 0
                while (true) {
                    coroutineContext.ensureActive()
                    val remote = URL(currentUrl)
                    val conn = (remote.openConnection() as HttpURLConnection).apply {
                        connectTimeout = 20_000
                        readTimeout = 60_000
                        requestMethod = "GET"
                        setRequestProperty("User-Agent", "ArkMobile/1.0")
                        if (already > 0L) setRequestProperty("Range", "bytes=$already-")
                        instanceFollowRedirects = false
                    }
                    responseCode = conn.responseCode
                    if (responseCode in 300..399 && redirects < 5) {
                        val loc = conn.getHeaderField("Location")
                        conn.disconnect()
                        if (!loc.isNullOrBlank()) {
                            currentUrl = URL(remote, loc).toString()
                            redirects++
                            continue
                        }
                    }
                    connection = conn
                    break
                }
                val activeConnection = connection
                val rangeTotal = activeConnection.getHeaderField("Content-Range")
                    ?.substringAfter('/', "")?.trim()?.toLongOrNull()
                val alreadyComplete = responseCode == 416 && already > 0L &&
                    (already == model.exactBytes || rangeTotal == already)
                if (responseCode == 416 && !alreadyComplete) {
                    partialFile.delete()
                    error("Server returned HTTP 416 for the partial download; the partial file was removed.")
                }
                if (!alreadyComplete && responseCode !in 200..299) {
                    error("Server returned HTTP $responseCode")
                }
                val active = activeConnection
                val append = responseCode == 206
                if (append) {
                    val start = active.getHeaderField("Content-Range")
                        ?.substringAfter("bytes ", "")?.substringBefore("-")?.toLongOrNull()
                    if (start != null && start != already) {
                        partialFile.delete()
                        error("The unfinished model file does not match the server; the partial file was removed.")
                    }
                }
                val contentLength = active.contentLengthLong
                val totalBytes = when {
                    append && contentLength > 0L -> already + contentLength
                    rangeTotal != null && rangeTotal > 0L -> rangeTotal
                    contentLength > 0L -> contentLength
                    else -> model.exactBytes
                }
                if (model.exactBytes > 0L && totalBytes > 0L && totalBytes != model.exactBytes) {
                    error("The server file is $totalBytes bytes, not the pinned ${model.exactBytes}.")
                }
                var bytesWritten = if (alreadyComplete || append) already else 0L
                if (!alreadyComplete) {
                    active.inputStream.use { input ->
                        FileOutputStream(partialFile, append).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var lastUpdate = SystemClock.elapsedRealtime()
                            while (true) {
                                coroutineContext.ensureActive()
                                val read = input.read(buffer)
                                if (read <= 0) break
                                output.write(buffer, 0, read)
                                bytesWritten += read
                                val now = SystemClock.elapsedRealtime()
                                if (now - lastUpdate > 150) {
                                    lastUpdate = now
                                    publishProgress(model.fileName, bytesWritten, totalBytes)
                                }
                            }
                            output.flush()
                        }
                    }
                }
                if (bytesWritten <= 0L) error("Downloaded file was empty")
                if (totalBytes > 0L && bytesWritten != totalBytes) {
                    error("Incomplete download ($bytesWritten / $totalBytes bytes)")
                }
                if (model.exactBytes > 0L && partialFile.length() != model.exactBytes) {
                    error("Downloaded file is ${partialFile.length()} bytes, not ${model.exactBytes}.")
                }
                _ui.value = Ui(
                    fileName = model.fileName,
                    running = true,
                    percent = 100,
                    writtenBytes = partialFile.length(),
                    totalBytes = model.exactBytes,
                    message = CHECKING_MESSAGE,
                )
                var checksum = ""
                if (model.sha256.isNotBlank() && partialFile.length() < 50 * 1024 * 1024L) {
                    checksum = FileDigest.sha256(partialFile)
                    if (!checksum.equals(model.sha256, ignoreCase = true)) {
                        partialFile.delete()
                        error("The download did not match the published checksum.")
                    }
                }
                if (targetFile.exists() && !targetFile.delete()) error("Could not replace the existing model file")
                if (!partialFile.renameTo(targetFile)) error("Could not save the downloaded model file")
                remember(modelsDir, model, targetFile.length(), checksum)
                _ui.value = Ui(
                    fileName = model.fileName,
                    finished = true,
                    percent = 100,
                    writtenBytes = targetFile.length(),
                    totalBytes = model.exactBytes,
                )
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                _ui.value = Ui(fileName = model.fileName, failed = true, message = "cancelled")
                throw cancelled
            } catch (error: Exception) {
                if (partialFile.isFile && model.exactBytes > 0L && partialFile.length() > model.exactBytes) {
                    partialFile.delete()
                }
                _ui.value = Ui(fileName = model.fileName, failed = true, message = error.message.orEmpty())
            } finally {
                connection?.disconnect()
            }
        }
        return true
    }

    private fun publishProgress(fileName: String, writtenBytes: Long, totalBytes: Long) {
        val percent = if (totalBytes > 0L) {
            ((writtenBytes * 100L) / totalBytes).toInt().coerceIn(0, 99)
        } else {
            0
        }
        _ui.value = Ui(
            fileName = fileName,
            running = true,
            percent = percent,
            writtenBytes = writtenBytes,
            totalBytes = totalBytes,
        )
    }

    private fun remember(modelsDir: File, model: LiteRtChatCatalog.Model, bytes: Long, checksum: String) {
        val existing = LiteRtModelRegistry.read(modelsDir)[model.fileName]
        if (existing != null && existing.bytes == bytes && existing.sha256.isNotBlank()) return
        val sha = checksum.ifBlank { existing?.sha256.orEmpty() }
        LiteRtModelRegistry.record(modelsDir, LiteRtRegistryEntry(model.fileName, bytes, sha))
    }
}
