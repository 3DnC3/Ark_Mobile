package com.example.arkmobile.synthesize

import com.example.arkmobile.pack.CheckedReplace
import com.example.arkmobile.pack.FileDigest
import java.io.File
import java.io.FileOutputStream

/**
 * One answer-model file under app storage. The stamp is written only after
 * the new bytes pass [AnswerModelPolicy]. A failed check leaves the previous
 * file in place.
 */
internal object AnswerModelFiles {
    private val gate = Any()

    fun directory(root: File): File = File(root, AnswerModelPolicy.DIRECTORY)

    fun finalFile(root: File): File = File(directory(root), AnswerModelPolicy.FILE_NAME)

    fun stampFile(root: File): File = File(directory(root), "install.sha256")

    fun isActive(root: File): Boolean {
        val file = finalFile(root)
        val stamp = stampFile(root)
        if (!file.isFile || !stamp.isFile) return false
        val line = stamp.readText().lineSequence().firstOrNull().orEmpty()
        val parts = line.split(' ')
        if (parts.size != 3) return false
        val bytes = parts[1].toLongOrNull() ?: return false
        return file.length() == bytes && line == stampLine(parts[0], bytes)
    }

    fun hasPartial(root: File): Boolean {
        val incoming = CheckedReplace.incomingFile(finalFile(root))
        return incoming.isFile && incoming.length() in 1 until AnswerModelPolicy.LARGE_MAX_BYTES
    }

    fun activate(root: File, usableBytes: Long, allowLarge: Boolean, totalRam: Long): String =
        synchronized(gate) {
            val destination = finalFile(root)
            val incoming = CheckedReplace.incomingFile(destination)
            val incomingReady = incoming.isFile && ready(incoming, allowLarge, totalRam)
            val destinationReady = destination.isFile && ready(destination, allowLarge, totalRam)
            if (!incomingReady && !destinationReady) {
                val why = if (incoming.isFile) {
                    val message = decisionFor(incoming, allowLarge, totalRam)
                    incoming.delete()
                    message
                } else {
                    decisionFor(destination, allowLarge, totalRam)
                }
                return why ?: "The answer model is not installed. Passages still show without it."
            }
            if (incomingReady) {
                val error = CheckedReplace.replace(
                    destination = destination,
                    incoming = incoming,
                    usableBytes = usableBytes,
                    retainBackup = true,
                    valid = { ready(it, allowLarge, totalRam) },
                )
                if (error != null) return "$error The installed model was left as it is."
            }
            if (!ready(destination, allowLarge, totalRam)) {
                CheckedReplace.restoreBackup(destination)
                return "The answer model was not verified, so it was not activated. " +
                    "The installed model was left as it is."
            }
            val sha = if (FileDigest.matches(destination, AnswerModelPolicy.SHA256, AnswerModelPolicy.BYTES)) {
                AnswerModelPolicy.SHA256
            } else {
                FileDigest.sha256(destination)
            }
            writeStamp(root, sha, destination.length())
            CheckedReplace.deleteBackup(destination)
            incoming.delete()
            "The answer model is installed. It loads only when you ask for an answer."
        }

    private fun ready(file: File, allowLarge: Boolean, totalRam: Long): Boolean {
        if (!file.isFile) return false
        return decisionFor(file, allowLarge, totalRam) == null
    }

    private fun decisionFor(file: File, allowLarge: Boolean, totalRam: Long): String? {
        if (!file.isFile) return "The answer model is not installed. Passages still show without it."
        val published = AnswerModelPolicy.SHA256.isNotBlank() && FileDigest.matches(file, AnswerModelPolicy.SHA256, AnswerModelPolicy.BYTES)
        return AnswerModelPolicy.refusal(
            length = file.length(),
            publishedMatch = published,
            gguf = isGguf(file),
            allowLarge = allowLarge,
            totalRam = totalRam,
        )
    }

    private fun isGguf(file: File): Boolean {
        if (!file.isFile || file.length() < 4L) return false
        return file.inputStream().use { input ->
            val magic = ByteArray(4)
            input.read(magic) == 4 &&
                magic[0] == 'G'.code.toByte() &&
                magic[1] == 'G'.code.toByte() &&
                magic[2] == 'U'.code.toByte() &&
                magic[3] == 'F'.code.toByte()
        }
    }

    private fun writeStamp(root: File, sha256: String, bytes: Long) {
        val stamp = stampFile(root)
        stamp.parentFile?.mkdirs()
        FileOutputStream(stamp).use { output ->
            output.write(stampLine(sha256, bytes).toByteArray(Charsets.UTF_8))
            output.write('\n'.code)
            output.fd.sync()
        }
    }

    private fun stampLine(sha256: String, bytes: Long): String =
        "$sha256 $bytes ${AnswerModelPolicy.FILE_NAME}"
}
