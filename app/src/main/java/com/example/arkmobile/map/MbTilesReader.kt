package com.example.arkmobile.map

import android.database.sqlite.SQLiteDatabase
import java.io.Closeable
import java.io.File

/**
 * Opens an MBTiles SQLite database read-only and reads its metadata.
 */
class MbTilesReader private constructor(
    private val database: SQLiteDatabase,
    val info: MbTilesInfo,
) : Closeable {

    private val lock = Any()

    override fun close() {
        synchronized(lock) {
            if (database.isOpen) database.close()
        }
    }

    companion object {
        fun open(file: File): Result<MbTilesReader> {
            if (!file.isFile) {
                return Result.failure(
                    MapException("Map file was not found: ${file.name}", MapFileType.MBTILES),
                )
            }
            val database = try {
                SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
            } catch (e: Exception) {
                return Result.failure(
                    MapException(
                        "Could not open MBTiles database: ${e.message ?: "the file is corrupted"}",
                        MapFileType.MBTILES,
                        e,
                    ),
                )
            }
            return try {
                val tables = mutableSetOf<String>()
                database.rawQuery(MbTilesSql.TABLES, null).use { cursor ->
                    while (cursor.moveToNext()) {
                        tables += cursor.getString(0)
                    }
                }
                val metadata = linkedMapOf<String, String>()
                if (tables.any { it.equals("metadata", ignoreCase = true) }) {
                    database.rawQuery(MbTilesSql.METADATA, null).use { cursor ->
                        while (cursor.moveToNext()) {
                            metadata[cursor.getString(0)] = cursor.getString(1) ?: ""
                        }
                    }
                }
                val legacy = tables.none { it.equals("tiles", ignoreCase = true) } &&
                    tables.any { it.equals("map", ignoreCase = true) }
                val countSql = if (legacy) MbTilesSql.LEGACY_COUNT else MbTilesSql.COUNT
                val tileCount = if (tables.any { it.equals("tiles", ignoreCase = true) } || legacy) {
                    database.rawQuery(countSql, null).use { cursor ->
                        if (cursor.moveToFirst()) cursor.getLong(0) else 0L
                    }
                } else {
                    0L
                }
                val sample = readSample(database, legacy)
                val info = MbTilesCatalog.inspect(tables, metadata, tileCount, sample).getOrElse { error ->
                    database.close()
                    return Result.failure(error)
                }
                Result.success(MbTilesReader(database, info))
            } catch (e: Exception) {
                database.close()
                Result.failure(
                    MapException(
                        "Could not read MBTiles metadata: ${e.message ?: "the file is corrupted"}",
                        MapFileType.MBTILES,
                        e,
                    ),
                )
            }
        }

        private fun readSample(database: SQLiteDatabase, legacy: Boolean): ByteArray? {
            val sql = if (legacy) MbTilesSql.LEGACY_SAMPLE else MbTilesSql.SAMPLE
            return try {
                database.rawQuery(sql, null).use { cursor ->
                    if (!cursor.moveToFirst() || cursor.isNull(0)) return null
                    val blob = cursor.getBlob(0) ?: return null
                    blob.copyOf(minOf(16, blob.size))
                }
            } catch (_: Exception) {
                null
            }
        }
    }
}
