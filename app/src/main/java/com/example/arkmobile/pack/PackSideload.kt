package com.example.arkmobile.pack

import com.example.arkmobile.sqlite.SearchSqlite
import java.io.File

/**
 * Replaces the core pack only after the staged copy's pack_meta matches
 * [EmbedderContract]. A failed check leaves the installed pack in place.
 * This does not write vectors into the core pack.
 */
internal object PackSideload {
    private val gate = Any()

    fun install(root: File, source: File, usableBytes: Long): String = synchronized(gate) {
        if (!source.isFile) return "The selected pack is missing."
        val destination = File(root, EmbedderContract.PACK_FILE)
        val incoming = CheckedReplace.incomingFile(destination)
        val freed = if (incoming.isFile) incoming.length() else 0L
        val copyNeed = (source.length() - freed).coerceAtLeast(0L)
        val replaceNeed = CheckedReplace.bytesNeeded(destination, source)
        val usable = usableBytes.coerceAtLeast(0L)
        if (copyNeed > usable || replaceNeed > usable - copyNeed) {
            return "There is not enough free space left after the 5% reserve. The installed pack was left as it is."
        }
        if (incoming.exists() && !incoming.delete()) {
            return "The unfinished pack copy could not be replaced. The installed pack was left as it is."
        }
        val copied = CheckedReplace.copyNew(source, incoming)
        if (copied != null) return "$copied The installed pack was left as it is."
        activateIncoming(root, usable)
    }

    /** Checks the incoming core pack and replaces the installed file only after that. */
    fun activateIncoming(root: File, usableBytes: Long): String = synchronized(gate) {
        val destination = File(root, EmbedderContract.PACK_FILE)
        val incoming = CheckedReplace.incomingFile(destination)
        val staged = rejection(incoming)
        if (staged != null) {
            incoming.delete()
            return "$staged The installed pack was left as it is."
        }
        val error = CheckedReplace.replace(
            destination = destination,
            incoming = incoming,
            usableBytes = usableBytes.coerceAtLeast(0L),
            retainBackup = false,
            valid = { rejection(it) == null },
        )
        if (error != null) return "$error The installed pack was left as it is."
        incoming.delete()
        "The manual pack is installed."
    }

    fun rejection(file: File): String? {
        if (!file.isFile || file.length() < 16L) return "This file is not a manual pack."
        val header = ByteArray(16)
        val read = file.inputStream().use { it.read(header) }
        if (read < 16) return "This file is not a manual pack."
        if (!header.toString(Charsets.ISO_8859_1).startsWith("SQLite format 3")) {
            return "This file is not a manual pack."
        }
        return try {
            SearchSqlite.openReadOnly(file.absolutePath).use { database ->
                val values = linkedMapOf<String, String>()
                database.rawQuery("SELECT key, value FROM pack_meta", null).use { cursor ->
                    while (cursor.moveToNext()) {
                        values[cursor.getString(0)] = cursor.getString(1)
                    }
                }
                val meta = PackMeta.from(values) ?: return "This file is missing pack identity records."
                meta.rejection()
            }
        } catch (_: Exception) {
            "This file could not be read as a manual pack."
        }
    }
}
