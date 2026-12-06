package com.example.arkmobile.map

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.Closeable
import java.io.File

/**
 * Opens an MBTiles SQLite database read-only and loads only the tiles needed for the current view.
 */
class MbTilesReader private constructor(
    private val database: SQLiteDatabase,
    val info: MbTilesInfo,
) : Closeable {

    private val lock = Any()

    fun loadRasterWindow(zoom: Int, span: Int = 3): List<PlacedRasterTile> {
        synchronized(lock) {
        if (!database.isOpen || !info.raster) return emptyList()
        val z = zoom.coerceIn(info.minZoom, info.maxZoom)
        val center = info.center ?: info.bounds?.center ?: GeoPointData(0.0, 0.0)
        val (centerX, centerY) = MbTilesCatalog.tileXY(center.longitude, center.latitude, z)
        val half = span / 2
        val tiles = ArrayList<PlacedRasterTile>(span * span)
        for (dy in -half..half) {
            for (dx in -half..half) {
                val x = centerX + dx
                val y = centerY + dy
                val n = 1 shl z
                if (x !in 0 until n || y !in 0 until n) continue
                val blob = readTile(z, x, MbTilesCatalog.xyzRowToTms(y, z)) ?: continue
                if (blob.size > MAX_TILE_BYTES) continue
                val bitmap = BitmapFactory.decodeByteArray(blob, 0, blob.size) ?: continue
                tiles += PlacedRasterTile(bitmap, dx + half, dy + half)
            }
        }
        return tiles
        }
    }

    /** How many stored tiles cover [bounds] at [zoom]. This does not decode features. */
    fun countCovering(bounds: BoundingBoxData, zoom: Int): Long {
        synchronized(lock) {
            if (!database.isOpen) return 0L
            val z = zoom.coerceIn(info.minZoom, info.maxZoom)
            val (minX, yNorth) = WebMercator.tileXY(bounds.minLongitude, bounds.maxLatitude, z)
            val (maxX, ySouth) = WebMercator.tileXY(bounds.maxLongitude, bounds.minLatitude, z)
            val minTms = WebMercator.xyzRowToTms(ySouth, z)
            val maxTms = WebMercator.xyzRowToTms(yNorth, z)
            val sql = if (info.legacySchema) MbTilesSql.LEGACY_COUNT_WINDOW else MbTilesSql.COUNT_WINDOW
            return database.rawQuery(
                sql,
                arrayOf(z.toString(), minX.toString(), maxX.toString(), minTms.toString(), maxTms.toString()),
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else 0L
            }
        }
    }

    private fun readTile(zoom: Int, column: Int, tmsRow: Int): ByteArray? {
        val sql = if (info.legacySchema) MbTilesSql.LEGACY_TILE else MbTilesSql.TILE
        database.rawQuery(sql, arrayOf(zoom.toString(), column.toString(), tmsRow.toString())).use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(0)) return null
            return cursor.getBlob(0)
        }
    }

    override fun close() {
        synchronized(lock) {
            if (database.isOpen) database.close()
        }
    }

    companion object {
        const val MAX_TILE_BYTES = 8 * 1024 * 1024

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

data class PlacedRasterTile(
    val bitmap: Bitmap,
    val gridX: Int,
    val gridY: Int,
)
