package com.example.arkmobile.shared.model

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import com.example.arkmobile.shared.LlamaChat
import com.example.arkmobile.shared.engineThreads
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

internal class AndroidModelPlatform(private val appContext: Context) : ModelPlatform {
    private val dir: File = File(appContext.filesDir, "models").apply { mkdirs() }

    @Volatile private var stopDownload = false
    @Volatile private var connection: HttpURLConnection? = null

    override fun totalRamBytes(): Long? {
        val manager = appContext.getSystemService(ActivityManager::class.java) ?: return null
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return info.totalMem.takeIf { it > 0L }
    }

    override fun freeBytes(): Long = StatFs(dir.absolutePath).availableBytes

    override fun readyBytes(fileName: String): Long = lengthOf(fileName)

    override fun partialBytes(fileName: String): Long = lengthOf("$fileName.partial")

    override fun readyPath(fileName: String): String? {
        val file = File(dir, fileName)
        return if (file.isFile && file.length() > 0L) file.absolutePath else null
    }

    override fun cancelDownload() {
        stopDownload = true
        connection?.disconnect()
    }

    override fun delete(fileName: String) {
        File(dir, fileName).delete()
        File(dir, "$fileName.partial").delete()
    }

    @Synchronized
    override fun load(path: String, contextTokens: Int): String? =
        LlamaChat.load(path, contextTokens, engineThreads())

    @Synchronized
    override fun switchModel(path: String, contextTokens: Int): String? {
        LlamaChat.unload()
        return LlamaChat.load(path, contextTokens, engineThreads())
    }

    override fun lastModified(fileName: String): Long? {
        val file = File(dir, fileName)
        return if (file.isFile) file.lastModified() else null
    }

    override fun stream(
        userText: String,
        fallbackPrompt: String,
        maxTokens: Int,
        onToken: (String) -> Unit,
    ): String? = LlamaChat.stream(userText, fallbackPrompt, maxTokens, onToken)

    override fun cancelGeneration() = LlamaChat.cancel()

    @Synchronized
    override fun unload() = LlamaChat.unload()

    override fun download(model: CatalogModel, onProgress: (Long) -> Unit): TransferResult {
        if (!downloadAllowed(freeBytes(), model)) return TransferResult.NoSpace
        stopDownload = false
        val partial = File(dir, model.fileName + ".partial")
        val ready = File(dir, model.fileName)
        if (ready.isFile && ready.length() == model.bytes) return TransferResult.Finished
        return try {
            val offset = if (partial.isFile) partial.length() else 0L
            val conn = open(model.url, offset)
            connection = conn
            val code = conn.responseCode
            if (stopDownload) {
                conn.disconnect()
                return TransferResult.Cancelled
            }
            if (code == 416 && offset > 0L) {
                conn.disconnect()
                return accept(partial, ready, model)
            }
            if (code != 200 && code != 206) {
                conn.disconnect()
                return TransferResult.Interrupted
            }
            val append = code == 206
            var got = if (append) offset else 0L
            FileOutputStream(partial, append).use { output ->
                conn.inputStream.use { input ->
                    val buffer = ByteArray(256 * 1024)
                    while (!stopDownload) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        got += count
                        onProgress(got)
                    }
                    output.flush()
                }
            }
            conn.disconnect()
            if (stopDownload) TransferResult.Cancelled else accept(partial, ready, model)
        } catch (_: Exception) {
            if (stopDownload) TransferResult.Cancelled else TransferResult.Interrupted
        } finally {
            connection = null
        }
    }

    private fun accept(partial: File, ready: File, model: CatalogModel): TransferResult {
        val hash = sha256Hex(partial) ?: return TransferResult.Cancelled
        if (!sha256Matches(hash, model.sha256)) {
            partial.delete()
            return TransferResult.Mismatch
        }
        if (ready.exists() && !ready.delete()) return TransferResult.Interrupted
        if (!partial.renameTo(ready)) {
            partial.copyTo(ready, overwrite = true)
            partial.delete()
        }
        return TransferResult.Finished
    }

    private fun sha256Hex(file: File): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (!stopDownload) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        if (stopDownload) return null
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun open(url: String, offset: Long): HttpURLConnection {
        var current = url
        repeat(5) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 30_000
                readTimeout = 60_000
                setRequestProperty("User-Agent", "ArkMobile")
                if (offset > 0L) setRequestProperty("Range", "bytes=$offset-")
            }
            conn.connect()
            val code = conn.responseCode
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                val next = conn.getHeaderField("Location")
                conn.disconnect()
                if (next.isNullOrBlank()) return conn
                current = if (next.startsWith("http")) next else URL(URL(current), next).toString()
            } else {
                return conn
            }
        }
        return URL(current).openConnection() as HttpURLConnection
    }

    private fun lengthOf(name: String): Long {
        val file = File(dir, name)
        return if (file.isFile) file.length() else 0L
    }
}
