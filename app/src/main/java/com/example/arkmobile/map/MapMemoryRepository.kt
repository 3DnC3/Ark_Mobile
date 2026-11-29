package com.example.arkmobile.map

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import java.io.Closeable
import java.util.UUID

/**
 * Data repository for managing saved Map Memory location pins.
 * All database calls are synchronized for thread-safe access.
 */
class MapMemoryRepository(context: Context) : Closeable {

    private val dbHelper = MapMemoryDatabase(context)

    @Synchronized
    fun insertPin(
        latitude: Double,
        longitude: Double,
        title: String,
        notes: String = "",
        source: String = MapMemoryPin.SOURCE_MAP_TAP,
        accuracyMeters: Float? = null,
        regionId: String? = null,
        id: String = UUID.randomUUID().toString(),
    ): MapMemoryPin {
        val pin = MapMemoryPin(
            id = id,
            latitude = latitude,
            longitude = longitude,
            title = title.trim().ifBlank { "Saved Location" },
            notes = notes.trim(),
            timestamp = System.currentTimeMillis(),
            source = source,
            accuracyMeters = accuracyMeters,
            regionId = regionId,
        )
        savePin(pin)
        return pin
    }

    @Synchronized
    fun savePin(pin: MapMemoryPin): Boolean {
        val db = dbHelper.writableDatabase
        val values = ContentValues().apply {
            put(MapMemoryDatabase.COL_ID, pin.id)
            put(MapMemoryDatabase.COL_LATITUDE, pin.latitude)
            put(MapMemoryDatabase.COL_LONGITUDE, pin.longitude)
            put(MapMemoryDatabase.COL_TITLE, pin.title)
            put(MapMemoryDatabase.COL_NOTES, pin.notes)
            put(MapMemoryDatabase.COL_TIMESTAMP, pin.timestamp)
            put(MapMemoryDatabase.COL_SOURCE, pin.source)
            put(MapMemoryDatabase.COL_ACCURACY_METERS, pin.accuracyMeters)
            put(MapMemoryDatabase.COL_REGION_ID, pin.regionId)
        }
        val result = db.insertWithOnConflict(
            MapMemoryDatabase.TABLE_PINS,
            null,
            values,
            android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE,
        )
        return result != -1L
    }

    @Synchronized
    fun getPinById(id: String): MapMemoryPin? {
        val db = dbHelper.readableDatabase
        db.query(
            MapMemoryDatabase.TABLE_PINS,
            null,
            "${MapMemoryDatabase.COL_ID} = ?",
            arrayOf(id),
            null,
            null,
            null,
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                return parsePin(cursor)
            }
        }
        return null
    }

    @Synchronized
    fun getAllPins(): List<MapMemoryPin> {
        val db = dbHelper.readableDatabase
        val pins = mutableListOf<MapMemoryPin>()
        db.query(
            MapMemoryDatabase.TABLE_PINS,
            null,
            null,
            null,
            null,
            null,
            "${MapMemoryDatabase.COL_TIMESTAMP} DESC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                pins.add(parsePin(cursor))
            }
        }
        return pins
    }

    @Synchronized
    fun searchPins(query: String): List<MapMemoryPin> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return getAllPins()

        val db = dbHelper.readableDatabase
        val pins = mutableListOf<MapMemoryPin>()
        val wild = likePattern(trimmed)
        db.query(
            MapMemoryDatabase.TABLE_PINS,
            null,
            "${MapMemoryDatabase.COL_TITLE} LIKE ? ESCAPE '\\' OR ${MapMemoryDatabase.COL_NOTES} LIKE ? ESCAPE '\\'",
            arrayOf(wild, wild),
            null,
            null,
            "${MapMemoryDatabase.COL_TIMESTAMP} DESC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                pins.add(parsePin(cursor))
            }
        }
        return pins
    }

    @Synchronized
    fun deletePin(id: String): Boolean {
        val db = dbHelper.writableDatabase
        val count = db.delete(
            MapMemoryDatabase.TABLE_PINS,
            "${MapMemoryDatabase.COL_ID} = ?",
            arrayOf(id),
        )
        return count > 0
    }

    @Synchronized
    override fun close() {
        dbHelper.close()
    }

    companion object {
        fun likePattern(query: String): String {
            val escaped = query
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_")
            return "%$escaped%"
        }
    }

    private fun parsePin(cursor: Cursor): MapMemoryPin {
        val idIdx = cursor.getColumnIndexOrThrow(MapMemoryDatabase.COL_ID)
        val latIdx = cursor.getColumnIndexOrThrow(MapMemoryDatabase.COL_LATITUDE)
        val lonIdx = cursor.getColumnIndexOrThrow(MapMemoryDatabase.COL_LONGITUDE)
        val titleIdx = cursor.getColumnIndexOrThrow(MapMemoryDatabase.COL_TITLE)
        val notesIdx = cursor.getColumnIndexOrThrow(MapMemoryDatabase.COL_NOTES)
        val timeIdx = cursor.getColumnIndexOrThrow(MapMemoryDatabase.COL_TIMESTAMP)
        val sourceIdx = cursor.getColumnIndexOrThrow(MapMemoryDatabase.COL_SOURCE)
        val accIdx = cursor.getColumnIndexOrThrow(MapMemoryDatabase.COL_ACCURACY_METERS)
        val regionIdx = cursor.getColumnIndexOrThrow(MapMemoryDatabase.COL_REGION_ID)

        return MapMemoryPin(
            id = cursor.getString(idIdx),
            latitude = cursor.getDouble(latIdx),
            longitude = cursor.getDouble(lonIdx),
            title = cursor.getString(titleIdx),
            notes = cursor.getString(notesIdx) ?: "",
            timestamp = cursor.getLong(timeIdx),
            source = cursor.getString(sourceIdx) ?: MapMemoryPin.SOURCE_MAP_TAP,
            accuracyMeters = if (cursor.isNull(accIdx)) null else cursor.getFloat(accIdx),
            regionId = cursor.getString(regionIdx),
        )
    }
}
