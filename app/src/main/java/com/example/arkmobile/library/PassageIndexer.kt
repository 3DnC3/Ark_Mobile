package com.example.arkmobile.library

import android.content.Context
import timber.log.Timber
import java.io.File

/**
 * Fills the passage index from an extracted sidecar. The user's file is
 * only read through the sidecar that extraction already wrote. ZIM packs
 * are refused so search keeps using libzim.
 */
internal object PassageIndexer {

    private const val TAG = "ArkPassageIndex"

    fun writeSidecar(
        context: Context,
        libraryDir: File,
        relativePath: String,
        fileName: String,
        sidecar: File,
        sizeBytes: Long,
        lastModifiedMs: Long,
    ) {
        if (!PassageText.isPassageSource(File(fileName).extension) &&
            !PassageText.isPassageSource(relativePath.substringAfterLast('.'))
        ) {
            return
        }
        PassageIndexRepository(context.applicationContext, libraryDir).use { repository ->
            writeSidecar(repository, relativePath, fileName, sidecar, sizeBytes, lastModifiedMs)
        }
    }

    fun writeSidecar(
        repository: PassageIndexRepository,
        relativePath: String,
        fileName: String,
        sidecar: File,
        sizeBytes: Long,
        lastModifiedMs: Long,
    ) {
        if (!sidecar.isFile || sidecar.length() <= 0L) return
        val extension = fileName.substringAfterLast('.', "")
        if (!PassageText.isPassageSource(extension)) return
        val text = runCatching { readCapped(sidecar) }.getOrElse { error ->
            Timber.tag(TAG).w(error, "could not read extracted text for %s", fileName)
            return
        }
        repository.replace(
            relativePath,
            fileName,
            PassageText.split(fileName, text),
            sizeBytes,
            lastModifiedMs,
        )
    }

    private fun readCapped(file: File): String {
        file.bufferedReader(Charsets.UTF_8).use { reader ->
            val buffer = CharArray(8192)
            val text = StringBuilder()
            while (text.length < PassageText.MAX_READ_CHARS) {
                val count = reader.read(buffer)
                if (count < 0) break
                val room = PassageText.MAX_READ_CHARS - text.length
                text.append(buffer, 0, minOf(count, room))
            }
            return text.toString()
        }
    }
}
