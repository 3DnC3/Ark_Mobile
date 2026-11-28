package com.example.arkmobile.importing

import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * Bounded streaming helpers. Copies and header reads never pull a whole file into one array.
 */
object FileStreams {

    const val DEFAULT_BUFFER = 8 * 1024
    const val HEADER_BYTES = 1024

    fun readHeader(input: InputStream, maxBytes: Int = HEADER_BYTES): ByteArray {
        val buffer = ByteArray(maxBytes)
        var offset = 0
        while (offset < maxBytes) {
            val read = input.read(buffer, offset, maxBytes - offset)
            if (read < 0) break
            offset += read
        }
        return if (offset == buffer.size) buffer else buffer.copyOf(offset)
    }

    fun copy(
        input: InputStream,
        output: OutputStream,
        bufferSize: Int = DEFAULT_BUFFER,
        onBytes: (copied: Long) -> Unit = {},
    ): Long {
        val buffer = ByteArray(bufferSize.coerceIn(1, DEFAULT_BUFFER))
        var copied = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            copied += read
            onBytes(copied)
        }
        return copied
    }

    fun sanitizeFileName(raw: String): String {
        val leaf = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = leaf.replace(Regex("[^A-Za-z0-9._\\- ()]"), "_").trim(' ', '.')
        val bounded = cleaned.take(120)
        return bounded.ifBlank { "imported_file" }
    }

    fun withExtension(fileName: String, extension: String): String {
        if (fileName.endsWith(".$extension", ignoreCase = true)) return fileName
        return "$fileName.$extension"
    }

    fun uniqueFile(directory: File, fileName: String): File {
        directory.mkdirs()
        var candidate = File(directory, fileName)
        if (!candidate.exists()) return candidate
        val dot = fileName.lastIndexOf('.')
        val base = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var index = 1
        while (candidate.exists()) {
            candidate = File(directory, "$base ($index)$ext")
            index += 1
        }
        return candidate
    }
}
