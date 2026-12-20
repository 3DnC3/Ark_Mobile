package com.example.arkmobile.pack

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.arkmobile.storage.StorageCapacity
import com.example.arkmobile.synthesize.AnswerModelFiles
import com.example.arkmobile.synthesize.AnswerModelPolicy
import com.example.arkmobile.synthesize.AnswerModelPrefs
import java.io.File
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

/**
 * Sideload entry points for the manual-search screen. Downloads live in
 * [EmbedderDownload]. Neither path writes vectors into the core pack.
 */
internal object SurvivalDelivery {
    fun stageEmbedder(context: Context, uri: Uri, spec: EmbedderFiles.Spec): String {
        val root = context.getExternalFilesDir(null) ?: return "App storage is not available."
        val usable = usable(root) ?: return "Free space could not be read."
        val announced = sizeOf(context, uri)
        if (announced >= 0L && announced != spec.bytes) {
            return "This ${spec.label} file is $announced bytes. " +
                "The published file is ${spec.bytes} bytes. The installed embedder was left as it is."
        }
        val incoming = CheckedReplace.incomingFile(EmbedderFiles.finalFile(root, spec))
        val freed = if (incoming.isFile) incoming.length() else 0L
        val copyNeed = (spec.bytes - freed).coerceAtLeast(0L)
        if (copyNeed > usable) {
            return "There is not enough free space left after the 5% reserve. The installed embedder was left as it is."
        }
        if (incoming.exists() && !incoming.delete()) {
            return "The unfinished ${spec.label} file could not be replaced. The installed embedder was left as it is."
        }
        val copied = writeUri(context, uri, incoming, spec.bytes)
        if (copied != null) {
            if (incoming.exists()) incoming.delete()
            return "$copied The installed embedder was left as it is."
        }
        if (!FileDigest.matches(incoming, spec.sha256, spec.bytes)) {
            incoming.delete()
            return "The ${spec.label} checksum did not match. The installed embedder was left as it is."
        }
        val after = usable(root) ?: return "Free space could not be read."
        return finishEmbedder(context, EmbedderFiles.activate(root, after))
    }

    fun stagePack(context: Context, uri: Uri): String {
        val root = context.getExternalFilesDir(null) ?: return "App storage is not available."
        val usable = usable(root) ?: return "Free space could not be read."
        val destination = File(root, EmbedderContract.PACK_FILE)
        val incoming = CheckedReplace.incomingFile(destination)
        val announced = sizeOf(context, uri)
        val freed = if (incoming.isFile) incoming.length() else 0L
        val backup = if (destination.isFile) destination.length() else 0L
        if (announced >= 0L) {
            val copyNeed = (announced - freed).coerceAtLeast(0L)
            val growth = if (destination.isFile) {
                (announced - destination.length()).coerceAtLeast(0L)
            } else {
                announced
            }
            if (copyNeed > usable || backup + growth > usable - copyNeed) {
                return "There is not enough free space left after the 5% reserve. The installed pack was left as it is."
            }
        }
        if (incoming.exists() && !incoming.delete()) {
            return "The unfinished pack copy could not be replaced. The installed pack was left as it is."
        }
        val cap = if (announced >= 0L) announced else (usable - backup).coerceAtLeast(0L)
        val copied = writeUri(context, uri, incoming, cap)
        if (copied != null) {
            if (incoming.exists()) incoming.delete()
            return "$copied The installed pack was left as it is."
        }
        val after = usable(root) ?: return "Free space could not be read."
        return PackSideload.activateIncoming(root, after)
    }

    fun stageAnswerModel(context: Context, uri: Uri): String {
        val root = context.getExternalFilesDir(null) ?: return "App storage is not available."
        val usable = usable(root) ?: return "Free space could not be read."
        val allowLarge = AnswerModelPrefs.allowLarge(context)
        val ram = totalRam(context)
        val announced = sizeOf(context, uri)
        val cap = AnswerModelPolicy.copyCap(announced, allowLarge)
            ?: return "A larger answer model stays off. The installed model was left as it is."
        val destination = AnswerModelFiles.finalFile(root)
        val incoming = CheckedReplace.incomingFile(destination)
        val freed = if (incoming.isFile) incoming.length() else 0L
        val copyNeed = (cap - freed).coerceAtLeast(0L)
        val backup = if (destination.isFile) destination.length() else 0L
        if (copyNeed > usable || backup > usable - copyNeed) {
            return "There is not enough free space left after the 5% reserve. The installed model was left as it is."
        }
        if (incoming.exists() && !incoming.delete()) {
            return "The unfinished answer model could not be replaced. The installed model was left as it is."
        }
        val copied = writeUri(context, uri, incoming, cap)
        if (copied != null) {
            if (incoming.exists()) incoming.delete()
            return "$copied The installed model was left as it is."
        }
        val after = usable(root) ?: return "Free space could not be read."
        return AnswerModelFiles.activate(root, after, allowLarge, ram)
    }

    fun finishEmbedder(context: Context, message: String): String {
        val root = context.getExternalFilesDir(null) ?: return message
        if (!EmbedderFiles.isActive(root)) return message
        val user = File(root, EmbedderContract.USER_PACK_FILE)
        if (!user.isFile) return message
        val vectors = PackImporter.backfillVectors(user, OnnxPassageEmbedder(context))
        return "$message $vectors"
    }

    private fun totalRam(context: Context): Long {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return 0L
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return info.totalMem
    }

    private fun usable(root: File): Long? {
        root.mkdirs()
        return StorageCapacity.forDirectory(root)?.usableBytes
    }

    private fun sizeOf(context: Context, uri: Uri): Long {
        val cursor = context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?: return -1L
        cursor.use {
            if (!it.moveToFirst()) return -1L
            val index = it.getColumnIndex(OpenableColumns.SIZE)
            if (index < 0 || it.isNull(index)) return -1L
            return it.getLong(index)
        }
    }

    private fun writeUri(context: Context, uri: Uri, destination: File, maxBytes: Long): String? {
        if (maxBytes < 0L) return "The file could not be copied."
        if (destination.exists()) return "The destination already exists."
        val input = context.contentResolver.openInputStream(uri) ?: return "The selected file could not be opened."
        destination.parentFile?.mkdirs()
        var written = 0L
        var tooLarge = false
        return try {
            input.use { source ->
                FileChannel.open(
                    destination.toPath(),
                    StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE,
                ).use { channel ->
                    val output = Channels.newOutputStream(channel)
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        if (written + count > maxBytes) {
                            tooLarge = true
                            break
                        }
                        output.write(buffer, 0, count)
                        written += count
                    }
                    output.flush()
                    channel.force(true)
                }
            }
            if (tooLarge) {
                destination.delete()
                "The file is larger than the published size or the free space that is left."
            } else {
                null
            }
        } catch (error: Exception) {
            if (destination.exists()) destination.delete()
            error.message ?: "The file could not be copied."
        }
    }
}
