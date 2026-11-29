package com.example.arkmobile.map

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Manages the persistent Map Memory SQLite database (map_memory.db).
 * Independent of map file storage and library catalog lifecycles.
 */
class MapMemoryDatabase(context: Context) : SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_PINS (
                $COL_ID TEXT PRIMARY KEY,
                $COL_LATITUDE REAL NOT NULL,
                $COL_LONGITUDE REAL NOT NULL,
                $COL_TITLE TEXT NOT NULL,
                $COL_NOTES TEXT,
                $COL_TIMESTAMP INTEGER NOT NULL,
                $COL_SOURCE TEXT NOT NULL,
                $COL_ACCURACY_METERS REAL,
                $COL_REGION_ID TEXT
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Reserved for future schema migrations
    }

    companion object {
        const val DATABASE_NAME = "map_memory.db"
        const val DATABASE_VERSION = 1

        const val TABLE_PINS = "map_memory_pins"
        const val COL_ID = "id"
        const val COL_LATITUDE = "latitude"
        const val COL_LONGITUDE = "longitude"
        const val COL_TITLE = "title"
        const val COL_NOTES = "notes"
        const val COL_TIMESTAMP = "timestamp"
        const val COL_SOURCE = "source"
        const val COL_ACCURACY_METERS = "accuracy_meters"
        const val COL_REGION_ID = "region_id"
    }
}
