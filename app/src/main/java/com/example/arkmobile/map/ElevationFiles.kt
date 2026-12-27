package com.example.arkmobile.map

import com.example.arkmobile.LibraryStorageManager
import android.content.Context
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

internal data class ElevationTileRecord(
    val name: String,
    val bytes: Long,
    val etag: String,
    val savedOn: String,
    val url: String,
)

internal object ElevationFiles {
    fun directory(context: Context): File {
        val dir = File(LibraryStorageManager(context).mapsDir, "elevation")
        if (!dir.isDirectory) dir.mkdirs()
        return dir
    }

    fun manifest(directory: File): File = File(directory, "manifest.txt")

    fun records(directory: File): List<ElevationTileRecord> {
        val file = manifest(directory)
        if (!file.isFile) return emptyList()
        return file.readLines().mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size < 5) null
            else ElevationTileRecord(parts[0], parts[1].toLongOrNull() ?: return@mapNotNull null, parts[2], parts[3], parts[4])
        }
    }

    fun writeRecords(directory: File, records: List<ElevationTileRecord>) {
        val file = manifest(directory)
        val text = records.joinToString("\n") { record ->
            listOf(record.name, record.bytes.toString(), record.etag, record.savedOn, record.url).joinToString("\t")
        }
        file.writeText(text)
    }

    fun hasAny(directory: File): Boolean {
        return records(directory).any { record ->
            val file = File(directory, record.name + ".hgt.gz")
            file.isFile && file.length() == record.bytes
        }
    }

    fun installedBytes(directory: File): Long {
        return records(directory).sumOf { record ->
            val file = File(directory, record.name + ".hgt.gz")
            if (file.isFile && file.length() == record.bytes) file.length() else 0L
        }
    }

    fun fileFor(directory: File, name: String): File = File(directory, "$name.hgt.gz")

    fun deleteAll(directory: File) {
        directory.listFiles().orEmpty().forEach { file ->
            if (file.isFile) file.delete()
        }
    }

    fun gzipIsHgt(file: File): Boolean {
        return runCatching {
            GZIPInputStream(file.inputStream()).use { input ->
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > Skadi.UNCOMPRESSED_BYTES) return false
                }
                Skadi.isCompleteHgt(total)
            }
        }.getOrDefault(false)
    }

    fun md5(file: File): String {
        val digest = MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
