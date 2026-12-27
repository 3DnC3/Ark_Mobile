package com.example.arkmobile.importing

import com.example.arkmobile.document.DocumentFormats
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipFile

/**
 * Lists the supported documents inside a ZIP and copies one member with a size cap.
 * Nothing in the archive is executed. The ZIP itself is not a library document.
 */
object ZipArchiveImport {
    const val MAX_ENTRIES = 2_000
    const val MAX_ENTRY_BYTES = 128L * 1024 * 1024
    const val MAX_TOTAL_BYTES = 512L * 1024 * 1024
    private const val MAX_RATIO = 100L
    private const val RATIO_FLOOR = 1_000_000L

    data class Member(
        val entryName: String,
        val relativeFolder: String,
        val fileName: String,
        val extension: String,
    )

    data class Ignored(val entryName: String, val reason: String)

    data class Inspection(
        val members: List<Member>,
        val ignored: List<Ignored>,
        val archiveError: String? = null,
    )

    fun inspect(file: File): Inspection {
        return try {
            ZipFile(file).use { zip -> inspect(zip) }
        } catch (e: Exception) {
            Inspection(
                members = emptyList(),
                ignored = emptyList(),
                archiveError = "This ZIP archive could not be opened. ${e.message ?: "It is not a valid ZIP file."}",
            )
        }
    }

    fun copyMember(zip: ZipFile, entryName: String, output: OutputStream, maxBytes: Long = MAX_ENTRY_BYTES): Long {
        val entry = zip.getEntry(entryName)
            ?: throw IllegalArgumentException("The archive entry is missing.")
        if (entry.size > maxBytes) {
            throw IllegalStateException("The file is larger than the offline import limit.")
        }
        var written = 0L
        zip.getInputStream(entry).use { input ->
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                written += read
                if (written > maxBytes) {
                    throw IllegalStateException("The file grew past the offline import limit.")
                }
                output.write(buffer, 0, read)
            }
        }
        return written
    }

    private fun inspect(zip: ZipFile): Inspection {
        val members = ArrayList<Member>()
        val ignored = ArrayList<Ignored>()
        var total = 0L
        var seen = 0
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            seen++
            if (seen > MAX_ENTRIES) {
                ignored += Ignored(entry.name, "the archive has more files than the offline import limit")
                break
            }
            if (entry.isDirectory) continue
            val unsafe = unsafePath(entry.name)
            if (unsafe != null) {
                ignored += Ignored(entry.name, unsafe)
                continue
            }
            val extension = DocumentFormats.extensionOf(entry.name)
            if (extension == "zip") {
                ignored += Ignored(entry.name, "a nested archive was not expanded")
                continue
            }
            if (extension !in DocumentFormats.indexedExtensions && extension != "zim") {
                ignored += Ignored(entry.name, "the file type is not a supported document")
                continue
            }
            val declared = entry.size
            if (declared > MAX_ENTRY_BYTES) {
                ignored += Ignored(entry.name, "the file is larger than the offline import limit")
                continue
            }
            val compressed = entry.compressedSize
            if (declared > RATIO_FLOOR && compressed > 0 && declared / compressed > MAX_RATIO) {
                ignored += Ignored(entry.name, "the file expands too far for its compressed size")
                continue
            }
            if (declared > 0 && total > MAX_TOTAL_BYTES - declared) {
                ignored += Ignored(entry.name, "the archive is larger than the offline import limit")
                continue
            }
            if (declared > 0) total += declared
            val normalized = entry.name.replace('\\', '/')
            val leaf = normalized.substringAfterLast('/')
            val folder = normalized.substringBeforeLast('/', "")
            members += Member(
                entryName = entry.name,
                relativeFolder = safeFolder(folder),
                fileName = FileStreams.sanitizeFileName(leaf),
                extension = extension,
            )
        }
        return Inspection(members, ignored)
    }

    private fun unsafePath(name: String): String? {
        val normalized = name.replace('\\', '/')
        if (normalized.startsWith("/") || normalized.startsWith("../") || normalized.contains(":")) {
            return "the path escapes the archive"
        }
        if (normalized.split('/').any { it == ".." || it.isBlank() && normalized.contains("//") }) {
            return "the path escapes the archive"
        }
        if (normalized.split('/').any { it == ".." }) return "the path escapes the archive"
        return null
    }

    private fun safeFolder(raw: String): String {
        if (raw.isBlank()) return ""
        return raw.split('/', '\\')
            .filter { it.isNotBlank() && it != "." && it != ".." }
            .joinToString("/") { FileStreams.sanitizeFileName(it) }
    }
}
