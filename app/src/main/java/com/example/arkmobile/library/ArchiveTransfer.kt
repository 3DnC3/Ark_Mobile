package com.example.arkmobile.library

import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.cancellation.CancellationException

sealed class TransferResult {
    data class Success(val bytes: Long) : TransferResult()
    data class Failure(
        val message: String,
        val resumable: Boolean,
        val certificateFailure: Boolean = false,
    ) : TransferResult()
}

/**
 * Streams one HTTP file to disk in 8 KB writes. The response is never held as one byte array.
 */
object ArchiveTransfer {

    /**
     * [expectedBytes] is an exact size from authoritative metadata or a pinned
     * manifest. Pass null (or 0) when a catalog exposes only a rounded display
     * label; the server's Content-Length/Content-Range then governs the transfer.
     */
    fun download(
        url: String,
        partial: File,
        expectedBytes: Long?,
        extension: String,
        onProgress: (written: Long, total: Long) -> Unit,
        skipFileTypeCheck: Boolean = false,
        sourceName: String = "",
        cancelled: () -> Boolean,
    ): TransferResult {
        if (cancelled()) throw CancellationException("Download cancelled")
        partial.parentFile?.mkdirs()
        val already = if (partial.isFile) partial.length() else 0L
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "ArkMobile/1.0")
            if (already > 0L) setRequestProperty("Range", "bytes=$already-")
        }
        try {
            val code = connection.responseCode
            if (code == 416 && already > 0L) {
                // 416 Range Not Satisfiable: if the partial already holds the whole
                // file (per the expected size or the Content-Range total), it is done.
                val completeSize = expectedBytes?.takeIf { it == already }
                    ?: rangeTotal(connection.getHeaderField("Content-Range"))?.takeIf { it == already }
                if (completeSize != null) {
                    return finish(partial, completeSize, extension, skipFileTypeCheck)
                }
            }
            if (code !in 200..299) {
                return TransferResult.Failure("The server returned HTTP $code.", resumable = already > 0L)
            }
            val range = connection.getHeaderField("Content-Range")
            val append = code == 206
            if (append) {
                val start = rangeStart(range)
                if (start != null && start != already) {
                    return TransferResult.Failure(
                        "The unfinished file does not match the server. Download the file again after it is removed.",
                        resumable = false,
                    )
                }
            }
            val announced = rangeTotal(range)
                ?: connection.contentLengthLong.takeIf { it > 0L }?.let { length ->
                    if (append) already + length else length
                }
            if (expectedBytes != null && expectedBytes > 0L && announced != null && announced != expectedBytes) {
                return TransferResult.Failure(
                    "The server reported $announced bytes, but the item metadata says $expectedBytes.",
                    resumable = already > 0L,
                )
            }
            val type = connection.contentType.orEmpty().substringBefore(';').trim()
            if (type.equals("text/html", true) || type.equals("application/xhtml+xml", true)) {
                return TransferResult.Failure(
                    "The server sent a web page instead of the file.",
                    resumable = already > 0L,
                )
            }
            val total = when {
                expectedBytes != null && expectedBytes > 0L -> expectedBytes
                announced != null && announced > 0L -> announced
                else -> 0L
            }
            var rejectedPage = false
            connection.inputStream.use { input ->
                FileOutputStream(partial, append).use { output ->
                    val buffer = ByteArray(8192)
                    var sinceReport = 0L
                    var lastReport = System.currentTimeMillis()
                    var checkedStart = append && already > 0L
                    while (true) {
                        if (cancelled()) throw CancellationException("Download cancelled")
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (!checkedStart) {
                            checkedStart = true
                            if (looksLikeHtml(buffer.copyOf(read))) {
                                rejectedPage = true
                                break
                            }
                        }
                        output.write(buffer, 0, read)
                        sinceReport += read
                        val now = System.currentTimeMillis()
                        if (sinceReport >= 256 * 1024 || now - lastReport >= 200) {
                            sinceReport = 0L
                            lastReport = now
                            onProgress(partial.length(), total)
                        }
                    }
                }
            }
            if (rejectedPage) {
                partial.delete()
                return TransferResult.Failure(
                    "The server sent a web page instead of the file.",
                    resumable = false,
                )
            }
            onProgress(partial.length(), total)
            val expected = when {
                expectedBytes != null && expectedBytes > 0L -> expectedBytes
                announced != null && announced > 0L -> announced
                else -> null
            }
            return finish(partial, expected, extension, skipFileTypeCheck)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val report = DownloadErrors.explain(sourceLabel(sourceName, url), url, e)
            val kept = partial.isFile && partial.length() > 0L
            if (report.certificateFailure && !kept) partial.delete()
            return TransferResult.Failure(
                message = report.message,
                resumable = kept && !report.certificateFailure,
                certificateFailure = report.certificateFailure,
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun finish(
        partial: File,
        expected: Long?,
        extension: String,
        skipFileTypeCheck: Boolean,
    ): TransferResult {
        val actual = partial.length()
        if (actual <= 0L) {
            return TransferResult.Failure("The download did not receive any data.", resumable = false)
        }
        if (expected != null && expected > 0L && actual != expected) {
            val early = actual < expected
            if (!early) partial.delete()
            val message = if (early) {
                "The download ended early at $actual of $expected bytes. It can be resumed."
            } else {
                "The downloaded file is larger than the server promised."
            }
            return TransferResult.Failure(message, resumable = early)
        }
        if (!skipFileTypeCheck) {
            val magic = headerProblem(extension, partial)
            if (magic != null) {
                partial.delete()
                return TransferResult.Failure(magic, resumable = false)
            }
        }
        return TransferResult.Success(actual)
    }

    internal fun looksLikeHtml(header: ByteArray): Boolean {
        val text = header.toString(Charsets.ISO_8859_1).trimStart().lowercase()
        return text.startsWith("<!doctype") ||
            text.startsWith("<html") ||
            text.startsWith("<head") ||
            text.startsWith("<body")
    }

    internal fun headerProblem(extension: String, file: File): String? {
        val header = file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            val count = input.read(buffer)
            if (count <= 0) return "The file is empty."
            buffer.copyOf(count)
        }
        if (looksLikeHtml(header)) return "The server sent a web page instead of the file."
        val text = header.toString(Charsets.ISO_8859_1)
        return when (LibraryPaths.normalizeExtension(extension)) {
            ".pdf" -> if (text.startsWith("%PDF")) null else "The file does not start with %PDF."
            ".docx", ".epub" -> if (header.size >= 2 && header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte()) {
                null
            } else {
                "The file is not a ${extension.uppercase()} package."
            }
            ".doc" -> if (
                header.size >= 4 &&
                header[0] == 0xD0.toByte() &&
                header[1] == 0xCF.toByte() &&
                header[2] == 0x11.toByte() &&
                header[3] == 0xE0.toByte()
            ) {
                null
            } else {
                "The file is not a Word document."
            }
            ".mbtiles" -> if (text.startsWith("SQLite format 3")) null else "The file is not an MBTiles database."
            ".gpx" -> if (text.contains("<gpx", ignoreCase = true)) null else "The file does not contain a GPX element."
            ".kml" -> if (text.contains("<kml", ignoreCase = true)) null else "The file does not contain a KML element."
            ".zim" -> if (
                header.size >= 4 &&
                header[0] == 0x5A.toByte() &&
                header[1] == 0x49.toByte() &&
                header[2] == 0x4D.toByte()
            ) {
                null
            } else {
                "The file does not start with a ZIM header."
            }
            ".html", ".htm" -> if (text.trimStart().lowercase().let { it.startsWith("<!doctype") || it.startsWith("<html") }) {
                null
            } else {
                "The file does not look like an HTML page."
            }
            ".txt", ".md", ".markdown", ".csv", ".json", ".xml", ".yaml", ".yml" -> null
            else -> "This app cannot store that file type."
        }
    }

    private fun sourceLabel(explicit: String, url: String): String {
        val given = explicit.trim()
        if (given.isNotEmpty()) return given
        val file = runCatching { URL(url).path }.getOrDefault("").substringAfterLast('/').trim()
        if (file.isNotEmpty()) return file
        return DownloadErrors.hostOf(url)
    }

    private fun rangeStart(header: String?): Long? =
        header?.substringAfter("bytes ", "")?.substringBefore('-')?.toLongOrNull()

    private fun rangeTotal(header: String?): Long? {
        val total = header?.substringAfter('/', "")?.trim().orEmpty()
        if (total.isEmpty() || total == "*") return null
        return total.toLongOrNull()
    }
}
