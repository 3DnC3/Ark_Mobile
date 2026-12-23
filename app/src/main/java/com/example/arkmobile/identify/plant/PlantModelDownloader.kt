package com.example.arkmobile.identify.plant

import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

data class PlantInstallProgress(
    val fileName: String,
    val written: Long,
    val total: Long,
)

internal class PlantHttpResult(
    val status: Int,
    val bodyLength: Long,
    val totalBytes: Long?,
    val location: String?,
    val stream: InputStream?,
    private val closeConnection: () -> Unit = {},
) : Closeable {
    override fun close() {
        runCatching { stream?.close() }
        closeConnection()
    }
}

internal fun interface PlantFetch {
    fun open(url: String, rangeStart: Long): PlantHttpResult
}

/**
 * One HTTP GET with redirects left to the caller. Range is requested when
 * [rangeStart] is past the first byte. The body is not buffered.
 */
internal object PlantHttpsFetch : PlantFetch {
    override fun open(url: String, rangeStart: Long): PlantHttpResult {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "ArkMobile/1.0")
            if (rangeStart > 0L) setRequestProperty("Range", "bytes=$rangeStart-")
        }
        val status = connection.responseCode
        val location = connection.getHeaderField("Location")
        val length = connection.contentLengthLong
        val total = PlantModelDownloader.rangeTotal(connection.getHeaderField("Content-Range"))
        if (status !in 200..299) {
            connection.disconnect()
            return PlantHttpResult(status, length, total, location, null)
        }
        return PlantHttpResult(status, length, total, location, connection.inputStream) {
            connection.disconnect()
        }
    }
}

internal object PlantModelDownloader {

    fun rangeTotal(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val slash = header.lastIndexOf('/')
        if (slash < 0 || slash == header.lastIndex) return null
        return header.substring(slash + 1).toLongOrNull()?.takeIf { it > 0L }
    }

    /**
     * Writes [spec] to [partial]. Returns null when the partial matches the
     * pinned size and SHA-256. A short partial is kept so the next call can
     * resume. A finished file with the wrong hash is deleted.
     */
    fun download(
        url: String,
        spec: PlantModelFile,
        partial: File,
        fetch: PlantFetch,
        cancelled: () -> Boolean,
        onFileBytes: (Long) -> Unit,
    ): String? {
        if (cancelled()) return "The download was cancelled."
        if (PlantModelStore.matches(partial, spec)) return null
        if (partial.isFile && partial.length() > spec.bytes) partial.delete()
        val start = if (partial.isFile) partial.length() else 0L
        val response = openTrusted(url, start, fetch)
            ?: return "The download was refused because the server is not the published model host."
        response.use { result ->
            val alreadyComplete = result.status == 416 && partial.length() == spec.bytes
            if (!alreadyComplete) {
                if (result.status !in 200..299) {
                    return "The server returned HTTP ${result.status}. Tap Download again to resume."
                }
                if (result.totalBytes != null && result.totalBytes != spec.bytes) {
                    return "The server reported ${result.totalBytes} bytes, but the published file is ${spec.bytes}."
                }
                val append = result.status == 206 && start > 0L
                if (!append && start > 0L && partial.isFile) partial.delete()
                val stream = result.stream
                    ?: return "The server returned no file."
                partial.parentFile?.mkdirs()
                var written = if (append && partial.isFile) partial.length() else 0L
                FileOutputStream(partial, append).use { output ->
                    val buffer = ByteArray(8192)
                    while (written < spec.bytes) {
                        if (cancelled()) return "The download was cancelled."
                        val read = stream.read(buffer)
                        if (read < 0) break
                        val room = (spec.bytes - written).toInt()
                        val count = read.coerceAtMost(room)
                        output.write(buffer, 0, count)
                        written += count
                        onFileBytes(written)
                        if (count < read) break
                    }
                    output.fd.sync()
                }
            }
        }
        if (!partial.isFile || partial.length() < spec.bytes) {
            return "The download ended early. Tap Download again to resume."
        }
        if (!PlantModelStore.matches(partial, spec)) {
            partial.delete()
            return "The ${spec.name} checksum did not match. The installed plant model was left as it is."
        }
        return null
    }

    private fun openTrusted(url: String, rangeStart: Long, fetch: PlantFetch): PlantHttpResult? {
        var current = url
        repeat(6) {
            if (!PlantModelHosts.allows(current)) return null
            val response = fetch.open(current, rangeStart)
            if (response.status !in 300..399) return response
            val location = response.location
            response.close()
            if (location.isNullOrBlank()) return null
            current = URL(URL(current), location).toString()
        }
        return null
    }
}
