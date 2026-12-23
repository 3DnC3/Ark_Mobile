package com.example.arkmobile

import android.content.Context
import android.os.SystemClock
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
 * so the next start resumes it.
 */
object ChatModelDownload {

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

    fun start(context: Context, fileName: String, url: String, expectedBytes: Long) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        val modelsDir = LibraryStorageManager(app).modelsDir
        val targetFile = File(modelsDir, fileName)
        val partialFile = File(modelsDir, "$fileName.partial")
        _ui.value = Ui(fileName = fileName, running = true)
        job = scope.launch {
            var connection: HttpURLConnection? = null
            try {
                if (!modelsDir.exists()) modelsDir.mkdirs()
                var already = if (partialFile.isFile) partialFile.length() else 0L
                if (already > 0L && expectedBytes > 0L && already > expectedBytes) {
                    partialFile.delete()
                    already = 0L
                }
                if (targetFile.isFile && expectedBytes > 0L && targetFile.length() == expectedBytes) {
                    _ui.value = Ui(fileName = fileName, finished = true, writtenBytes = targetFile.length(), totalBytes = expectedBytes, percent = 100)
                    return@launch
                }

                var currentUrl = url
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

                val rangeTotal = connection?.getHeaderField("Content-Range")
                    ?.substringAfter('/', "")?.trim()?.toLongOrNull()
                val alreadyComplete = responseCode == 416 && already > 0L &&
                    (already == expectedBytes || rangeTotal == already)
                if (responseCode == 416 && !alreadyComplete) {
                    partialFile.delete()
                    error("Server returned HTTP 416 for the partial download; the partial file was removed.")
                }
                if (!alreadyComplete && responseCode !in 200..299) {
                    error("Server returned HTTP $responseCode")
                }
                val active = connection ?: error("The download did not connect.")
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
                    contentLength > 0L -> contentLength
                    else -> expectedBytes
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
                                    val percent = if (totalBytes > 0L) {
                                        ((bytesWritten * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                    } else {
                                        0
                                    }
                                    _ui.value = Ui(
                                        fileName = fileName,
                                        running = true,
                                        percent = percent,
                                        writtenBytes = bytesWritten,
                                        totalBytes = totalBytes,
                                    )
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
                if (targetFile.exists() && !targetFile.delete()) error("Could not replace existing model file")
                if (!partialFile.renameTo(targetFile)) error("Could not save downloaded model file")
                _ui.value = Ui(
                    fileName = fileName,
                    finished = true,
                    percent = 100,
                    writtenBytes = bytesWritten,
                    totalBytes = totalBytes,
                )
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                _ui.value = Ui(fileName = fileName, failed = true, message = "cancelled")
                throw cancelled
            } catch (error: Exception) {
                if (partialFile.isFile && expectedBytes > 0L && partialFile.length() > expectedBytes) {
                    partialFile.delete()
                }
                _ui.value = Ui(fileName = fileName, failed = true, message = error.message.orEmpty())
            } finally {
                connection?.disconnect()
            }
        }
    }
}
