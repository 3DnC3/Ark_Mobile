package com.example.arkmobile.pack

import java.io.File
import java.io.FileOutputStream
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.FileAlreadyExistsException
import java.nio.file.StandardOpenOption

/**
 * Copies a file into place with exclusive create. A working destination is
 * backed up beside it and put back if the new bytes fail [valid].
 * [File.renameTo] is not used.
 */
internal object CheckedReplace {
    fun incomingFile(destination: File): File =
        File(destination.parentFile, destination.name + ".incoming")

    fun keptFile(destination: File): File =
        File(destination.parentFile, destination.name + ".kept")

    /**
     * Bytes still to write for a replacement that is already stored at
     * [incoming]. The destination's current bytes are not deleted first.
     */
    fun bytesNeeded(destination: File, incoming: File): Long {
        if (!incoming.isFile) return Long.MAX_VALUE
        if (!destination.exists()) return incoming.length()
        if (sameBytes(destination, incoming)) return 0L
        val kept = keptFile(destination)
        val backup = if (kept.isFile && sameBytes(kept, destination)) 0L else destination.length()
        val growth = (incoming.length() - destination.length()).coerceAtLeast(0L)
        return backup + growth
    }

    /**
     * If [destination] fails [valid] and a backup exists, copy the backup back.
     * A valid destination is left alone, including its backup.
     */
    fun restoreIfBroken(destination: File, valid: (File) -> Boolean) {
        if (destination.isFile && valid(destination)) return
        val kept = keptFile(destination)
        if (!kept.isFile) return
        if (destination.exists()) overwrite(kept, destination) else copyNew(kept, destination)
    }

    /** Copies [kept] over [destination] when the backup exists. */
    fun restoreBackup(destination: File) {
        val kept = keptFile(destination)
        if (!kept.isFile) return
        if (destination.exists()) overwrite(kept, destination) else copyNew(kept, destination)
    }

    fun deleteBackup(destination: File) {
        val kept = keptFile(destination)
        if (kept.isFile) kept.delete()
    }

    /**
     * Makes [destination] a copy of [incoming] after [incoming] passes [valid].
     * Returns null on success. The previous destination bytes stay in `.kept`
     * until success when [retainBackup] is false.
     */
    fun replace(
        destination: File,
        incoming: File,
        usableBytes: Long,
        retainBackup: Boolean,
        valid: (File) -> Boolean,
    ): String? {
        if (!incoming.isFile) return "The new file is missing."
        if (!valid(incoming)) return "The new file did not pass its check."
        restoreIfBroken(destination, valid)
        if (destination.isFile && sameBytes(destination, incoming)) return null
        val needed = bytesNeeded(destination, incoming)
        if (needed > usableBytes.coerceAtLeast(0L)) {
            return "There is not enough free space left after the 5% reserve to replace the installed file."
        }
        destination.parentFile?.mkdirs()
        if (!destination.exists()) {
            val error = copyNew(incoming, destination)
            if (error != null) return error
            if (!valid(destination)) {
                destination.delete()
                return "The installed copy failed its check."
            }
            return null
        }
        val kept = keptFile(destination)
        if (!kept.isFile || !sameBytes(kept, destination)) {
            if (kept.exists() && !kept.delete()) {
                return "The previous backup could not be replaced. The installed file was left as it is."
            }
            val error = copyNew(destination, kept)
            if (error != null) return error
            if (!sameBytes(kept, destination)) {
                kept.delete()
                return "The backup of the installed file did not match it. The installed file was left as it is."
            }
        }
        try {
            overwrite(incoming, destination)
        } catch (error: Exception) {
            overwrite(kept, destination)
            return "The new file could not be copied. The previous file is still in place."
        }
        if (!valid(destination)) {
            overwrite(kept, destination)
            return if (valid(destination)) {
                "The new file failed its check. The previous file is still in place."
            } else {
                "The new file failed its check. The previous file is in ${kept.name}."
            }
        }
        if (!retainBackup) kept.delete()
        return null
    }

    fun copyNew(source: File, destination: File): String? {
        if (destination.exists()) return "The destination already exists."
        destination.parentFile?.mkdirs()
        return try {
            FileChannel.open(
                destination.toPath(),
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE,
            ).use { channel ->
                val output = Channels.newOutputStream(channel)
                source.inputStream().use { input -> input.copyTo(output) }
                output.flush()
                channel.force(true)
            }
            if (destination.length() != source.length()) {
                destination.delete()
                "The copy ended early."
            } else {
                null
            }
        } catch (_: FileAlreadyExistsException) {
            "The destination already exists."
        } catch (error: Exception) {
            if (destination.isFile && destination.length() == 0L) destination.delete()
            error.message ?: "The file could not be copied (${error.javaClass.simpleName})."
        }
    }

    private fun overwrite(source: File, destination: File) {
        destination.parentFile?.mkdirs()
        FileOutputStream(destination).use { output ->
            source.inputStream().use { input -> input.copyTo(output) }
            output.fd.sync()
        }
    }

    private fun sameBytes(left: File, right: File): Boolean {
        if (!left.isFile || !right.isFile || left.length() != right.length()) return false
        return FileDigest.sha256(left) == FileDigest.sha256(right)
    }
}
