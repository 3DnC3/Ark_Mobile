package com.example.arkmobile.map

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

internal object PointBlob {
    fun encode(points: List<LonLat>): ByteArray {
        val buffer = ByteBuffer.allocate(4 + points.size * 16).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(points.size)
        for (point in points) {
            buffer.putDouble(point.lon)
            buffer.putDouble(point.lat)
        }
        return buffer.array()
    }

    fun decode(bytes: ByteArray): List<LonLat> {
        if (bytes.size < 4) return emptyList()
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = buffer.int
        if (count < 0 || 4 + count * 16 > bytes.size) return emptyList()
        return List(count) { LonLat(buffer.double, buffer.double) }
    }
}

/**
 * Road and place cache beside a Protomaps file. The graph is built from bytes
 * already on the phone. Building it does not download a second map.
 */
internal object RoadGraphs {
    private const val SCHEMA = "1"

    fun databaseFile(archive: File): File = File(archive.parentFile, archive.name + ".roads.db")

    fun isFresh(archive: File): Boolean {
        val database = databaseFile(archive)
        if (!database.isFile || database.length() <= 0L) return false
        return runCatching {
            SQLiteDatabase.openDatabase(database.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                val schemaOk = meta(db, "schema") == SCHEMA
                val bytesOk = meta(db, "source_bytes") == archive.length().toString()
                // A copied or rescanned map can change lastModified without changing bytes.
                schemaOk && bytesOk
            }
        }.getOrDefault(false)
    }

    fun build(archive: File, cancelled: () -> Boolean, onProgress: (String) -> Unit) {
        val destination = databaseFile(archive)
        val building = File(destination.parentFile, destination.name + ".building")
        if (building.exists()) building.delete()
        val db = SQLiteDatabase.openOrCreateDatabase(building, null)
        try {
            db.execSQL(
                "CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)",
            )
            db.execSQL(
                "CREATE TABLE segment(id INTEGER PRIMARY KEY, kind TEXT, detail TEXT, name TEXT, oneway INTEGER, min_lat REAL, max_lat REAL, min_lon REAL, max_lon REAL, pts BLOB)",
            )
            db.execSQL("CREATE INDEX segment_lat ON segment(min_lat, max_lat)")
            db.execSQL(
                "CREATE TABLE place(id INTEGER PRIMARY KEY, name TEXT, kind TEXT, lat REAL, lon REAL, address TEXT, phone TEXT)",
            )
            db.execSQL("CREATE INDEX place_name ON place(name)")
            db.execSQL("CREATE INDEX place_lat_lon ON place(lat, lon)")
            val segmentStmt = db.compileStatement(
                "INSERT INTO segment(kind, detail, name, oneway, min_lat, max_lat, min_lon, max_lon, pts) VALUES(?,?,?,?,?,?,?,?,?)",
            )
            val placeStmt = db.compileStatement(
                "INSERT INTO place(name, kind, lat, lon, address, phone) VALUES(?,?,?,?,?,?)",
            )
            val seenPlaces = HashSet<String>()
            var writes = 0
            db.beginTransaction()
            fun noteWrite() {
                writes += 1
                if (writes % 4000 == 0) {
                    db.setTransactionSuccessful()
                    db.endTransaction()
                    db.beginTransaction()
                }
            }
            RoadArchive.scan(
                file = archive,
                cancelled = cancelled,
                onProgress = { done, total ->
                    if (done == total || done % 400 == 0) onProgress("Reading roads $done of $total")
                },
                onSegment = segment@{ segment ->
                    if (cancelled()) return@segment
                    val lats = segment.points.map { it.lat }
                    val lons = segment.points.map { it.lon }
                    segmentStmt.bindString(1, segment.kind)
                    segmentStmt.bindString(2, segment.kindDetail)
                    segmentStmt.bindString(3, segment.name)
                    segmentStmt.bindLong(4, segment.oneway.toLong())
                    segmentStmt.bindDouble(5, lats.minOrNull() ?: 0.0)
                    segmentStmt.bindDouble(6, lats.maxOrNull() ?: 0.0)
                    segmentStmt.bindDouble(7, lons.minOrNull() ?: 0.0)
                    segmentStmt.bindDouble(8, lons.maxOrNull() ?: 0.0)
                    segmentStmt.bindBlob(9, PointBlob.encode(segment.points))
                    segmentStmt.executeInsert()
                    noteWrite()
                    if (segment.name.isNotBlank()) {
                        val mid = segment.points[segment.points.size / 2]
                        insertPlace(
                            placeStmt,
                            seenPlaces,
                            PlaceRecord(segment.name, "road", mid.lat, mid.lon),
                            ::noteWrite,
                        )
                    }
                },
                onPlace = { place ->
                    if (!cancelled()) insertPlace(placeStmt, seenPlaces, place, ::noteWrite)
                },
            )
            if (cancelled()) {
                db.endTransaction()
                db.close()
                building.delete()
                return
            }
            putMeta(db, "schema", SCHEMA)
            putMeta(db, "source_bytes", archive.length().toString())
            putMeta(db, "source_modified", archive.lastModified().toString())
            db.setTransactionSuccessful()
            db.endTransaction()
            db.close()
            if (destination.exists()) destination.delete()
            if (!building.renameTo(destination)) error("The road graph could not be saved.")
            File(building.parentFile, building.name + "-journal").delete()
            onProgress("Road graph ready")
        } catch (error: Exception) {
            runCatching { db.close() }
            building.delete()
            throw error
        }
    }

    fun route(archives: List<File>, from: LonLat, to: LonLat, mode: TravelMode): RouteResult? {
        val span = max(abs(from.lat - to.lat), abs(from.lon - to.lon))
        // A short trip does not need a 9 km corridor. The first box is about 2 km,
        // then it widens if that piece of the road network does not connect.
        var pad = max(0.02, span * 0.35)
        repeat(3) {
            val segments = loadCorridor(archives, from, to, pad)
            val result = RoadRouter.route(segments, from, to, mode)
            if (result != null) return result
            pad *= 2.2
        }
        return null
    }

    fun search(archives: List<File>, query: String, near: LonLat?, limit: Int = 40): List<PlaceHit> {
        val places = ArrayList<PlaceRecord>()
        val needle = query.trim()
        for (archive in archives) {
            if (!isFresh(archive)) continue
            read(databaseFile(archive)) { db ->
                if (needle.isEmpty() && near != null) {
                    db.rawQuery(
                        "SELECT name, kind, lat, lon, address, phone FROM place WHERE lat BETWEEN ? AND ? AND lon BETWEEN ? AND ? LIMIT 2500",
                        arrayOf(
                            (near.lat - 0.45).toString(),
                            (near.lat + 0.45).toString(),
                            (near.lon - 0.45).toString(),
                            (near.lon + 0.45).toString(),
                        ),
                    ).use { cursor -> collectPlaces(cursor, places) }
                } else if (needle.isNotEmpty()) {
                    val like = like(needle)
                    db.rawQuery(
                        "SELECT name, kind, lat, lon, address, phone FROM place WHERE name LIKE ? ESCAPE '\\' OR address LIKE ? ESCAPE '\\' OR kind LIKE ? ESCAPE '\\' LIMIT 400",
                        arrayOf(like, like, like),
                    ).use { cursor -> collectPlaces(cursor, places) }
                }
            }
        }
        return PlaceQuery.search(places, needle, near, limit)
    }

    fun nearby(archives: List<File>, near: LonLat, kinds: Set<String>, limit: Int = 40): List<PlaceHit> {
        return PlaceQuery.nearby(search(archives, "", near, 2500).map {
            PlaceRecord(it.name, it.kind, it.lat, it.lon, it.address, it.phone)
        }, near, kinds, limit)
    }

    private fun loadCorridor(archives: List<File>, from: LonLat, to: LonLat, pad: Double): List<RoadSegment> {
        val south = minOf(from.lat, to.lat) - pad
        val north = maxOf(from.lat, to.lat) + pad
        val west = minOf(from.lon, to.lon) - pad
        val east = maxOf(from.lon, to.lon) + pad
        val segments = ArrayList<RoadSegment>()
        for (archive in archives) {
            if (!isFresh(archive)) continue
            read(databaseFile(archive)) { db ->
                db.rawQuery(
                    "SELECT kind, detail, name, oneway, pts FROM segment WHERE max_lat >= ? AND min_lat <= ? AND max_lon >= ? AND min_lon <= ?",
                    arrayOf(south.toString(), north.toString(), west.toString(), east.toString()),
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val points = PointBlob.decode(cursor.getBlob(4))
                        if (points.size < 2) continue
                        segments += RoadSegment(
                            points = points,
                            kind = cursor.getString(0).orEmpty(),
                            kindDetail = cursor.getString(1).orEmpty(),
                            name = cursor.getString(2).orEmpty(),
                            oneway = cursor.getInt(3),
                        )
                    }
                }
            }
        }
        return segments
    }

    private fun insertPlace(
        statement: android.database.sqlite.SQLiteStatement,
        seen: MutableSet<String>,
        place: PlaceRecord,
        noteWrite: () -> Unit,
    ) {
        if (place.name.isBlank()) return
        val key = place.kind.lowercase() + "|" + place.name.lowercase() + "|" +
            (place.lat * 50).roundToInt() + "|" + (place.lon * 50).roundToInt()
        if (!seen.add(key)) return
        statement.bindString(1, place.name)
        statement.bindString(2, place.kind)
        statement.bindDouble(3, place.lat)
        statement.bindDouble(4, place.lon)
        statement.bindString(5, place.address)
        statement.bindString(6, place.phone)
        statement.executeInsert()
        noteWrite()
    }

    private fun collectPlaces(cursor: android.database.Cursor, into: MutableList<PlaceRecord>) {
        while (cursor.moveToNext()) {
            into += PlaceRecord(
                name = cursor.getString(0).orEmpty(),
                kind = cursor.getString(1).orEmpty(),
                lat = cursor.getDouble(2),
                lon = cursor.getDouble(3),
                address = cursor.getString(4).orEmpty(),
                phone = cursor.getString(5).orEmpty(),
            )
        }
    }

    private fun like(query: String): String {
        val escaped = query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        return "%$escaped%"
    }

    private fun read(file: File, block: (SQLiteDatabase) -> Unit) {
        if (!file.isFile) return
        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use(block)
    }

    private fun meta(db: SQLiteDatabase, key: String): String? {
        db.rawQuery("SELECT value FROM meta WHERE key = ?", arrayOf(key)).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    private fun putMeta(db: SQLiteDatabase, key: String, value: String) {
        db.execSQL("INSERT OR REPLACE INTO meta(key, value) VALUES(?, ?)", arrayOf(key, value))
    }
}
