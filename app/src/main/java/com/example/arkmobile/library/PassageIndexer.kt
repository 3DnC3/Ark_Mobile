package com.example.arkmobile.library

import android.content.Context
import timber.log.Timber
import java.io.File

/** Result of writing one sidecar into the passage index. */
internal data class PassageWriteResult(
    val written: Boolean,
    val complete: Boolean,
    val passageCount: Int,
    val note: String?,
)

/**
 * Fills the passage index from an extracted sidecar. The user's file is
 * only read through the sidecar that extraction already wrote. ZIM packs
 * are refused so search keeps using libzim.
 */
internal object PassageIndexer {

    private const val TAG = "ArkPassageIndex"

    /**
     * When set, the next passage write reports failure and does not insert rows.
     * Tests use this to simulate an indexer error. Cleared by that write.
     */
    @Volatile
    var failNextWrite: Boolean = false

    /**
     * Replaces the passages for one file. [PassageWriteResult.written] is false
     * when the sidecar cannot be read or the write fails. A file that is not a
     * passage source is reported written and complete without inserting rows.
     * A partial write still replaces rows and sets [PassageWriteResult.complete] false.
     */
    fun writeSidecar(
        context: Context,
        libraryDir: File,
        relativePath: String,
        fileName: String,
        sidecar: File,
        sizeBytes: Long,
        lastModifiedMs: Long,
    ): PassageWriteResult {
        if (!PassageText.isPassageSource(File(fileName).extension) &&
            !PassageText.isPassageSource(relativePath.substringAfterLast('.'))
        ) {
            return PassageWriteResult(written = true, complete = true, passageCount = 0, note = null)
        }
        return PassageIndexRepository(context.applicationContext, libraryDir).use { repository ->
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
    ): PassageWriteResult {
        val extension = fileName.substringAfterLast('.', "")
        if (!PassageText.isPassageSource(extension)) {
            return PassageWriteResult(written = true, complete = true, passageCount = 0, note = null)
        }
        if (failNextWrite) {
            failNextWrite = false
            return PassageWriteResult(
                written = false,
                complete = false,
                passageCount = 0,
                note = "Passage write failed.",
            )
        }
        if (!sidecar.isFile || sidecar.length() <= 0L) {
            return PassageWriteResult(
                written = false,
                complete = false,
                passageCount = 0,
                note = "Extracted text is missing.",
            )
        }
        val split = runCatching {
            sidecar.bufferedReader(Charsets.UTF_8).use { reader ->
                PassageText.splitReader(fileName, reader)
            }
        }.getOrElse { error ->
            Timber.tag(TAG).w(error, "could not read extracted text for %s", fileName)
            return PassageWriteResult(
                written = false,
                complete = false,
                passageCount = 0,
                note = "Could not read extracted text.",
            )
        }
        return runCatching {
            repository.replace(
                relativePath,
                fileName,
                split.drafts,
                sizeBytes,
                lastModifiedMs,
            )
            PassageWriteResult(
                written = true,
                complete = split.complete,
                passageCount = split.drafts.size,
                note = split.note,
            )
        }.getOrElse { error ->
            Timber.tag(TAG).w(error, "could not store passages for %s", fileName)
            PassageWriteResult(
                written = false,
                complete = false,
                passageCount = 0,
                note = "Could not store passages.",
            )
        }
    }
}
