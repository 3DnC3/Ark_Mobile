package com.example.arkmobile.library

import java.io.File
import java.security.MessageDigest

/**
 * Decides how the library index should treat files that changed, disappeared,
 * or repeat content that is already kept. The user's file is never a delete
 * target: [Action.REMOVE] and [Action.DUPLICATE] apply to index rows only.
 */
internal object LibraryIndexUpkeep {

    enum class Action {
        /** The indexed file still matches its recorded size and time. */
        UNCHANGED,

        /** The file is still there, but its size or time changed. */
        REINDEX,

        /** The indexed path is no longer a file in the library. */
        REMOVE,

        /** Another kept file has the same content. Skip this copy. */
        DUPLICATE,
    }

    data class Tracked(
        val relativePath: String,
        val sizeBytes: Long,
        val lastModifiedMs: Long,
    )

    data class Present(
        val relativePath: String,
        val sizeBytes: Long,
        val lastModifiedMs: Long,
    )

    /**
     * [contentKey] is called only when two present files share a size.
     * The kept copy is the earliest library-relative path. A tracked file
     * whose path is absent is [Action.REMOVE].
     */
    fun decide(
        tracked: List<Tracked>,
        present: List<Present>,
        contentKey: (relativePath: String) -> String,
    ): Map<String, Action> {
        val presentByPath = present.associateBy { it.relativePath }
        val trackedByPath = tracked.associateBy { it.relativePath }
        val actions = LinkedHashMap<String, Action>()
        for (row in tracked) {
            if (row.relativePath !in presentByPath) actions[row.relativePath] = Action.REMOVE
        }
        for (files in present.groupBy { it.sizeBytes }.values) {
            if (files.size == 1) {
                val file = files.single()
                val known = trackedByPath[file.relativePath] ?: continue
                actions[file.relativePath] = if (stampDiffers(known, file)) Action.REINDEX else Action.UNCHANGED
                continue
            }
            for (group in files.groupBy { contentKey(it.relativePath) }.values) {
                val keeper = group.minBy { it.relativePath }
                val known = trackedByPath[keeper.relativePath]
                if (known != null) {
                    actions[keeper.relativePath] =
                        if (stampDiffers(known, keeper)) Action.REINDEX else Action.UNCHANGED
                }
                for (extra in group) {
                    if (extra.relativePath != keeper.relativePath) {
                        actions[extra.relativePath] = Action.DUPLICATE
                    }
                }
            }
        }
        return actions
    }

    fun contentKey(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun stampDiffers(tracked: Tracked, present: Present): Boolean =
        tracked.sizeBytes != present.sizeBytes || tracked.lastModifiedMs != present.lastModifiedMs
}
