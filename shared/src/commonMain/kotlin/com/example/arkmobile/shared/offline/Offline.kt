package com.example.arkmobile.shared.offline

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

const val DOWNLOAD_HEADROOM_BYTES = 256L * 1024L * 1024L

const val WEB_BIBLE_URL =
    "https://github.com/midvash/bible-data/raw/main/versions/en/web/web.sqlite"

fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = 6_371_000.0
    val p1 = lat1 * PI / 180.0
    val p2 = lat2 * PI / 180.0
    val dLat = (lat2 - lat1) * PI / 180.0
    val dLon = (lon2 - lon1) * PI / 180.0
    val a = sin(dLat / 2).pow(2) + cos(p1) * cos(p2) * sin(dLon / 2).pow(2)
    return 2 * r * asin(sqrt(a.coerceIn(0.0, 1.0)))
}

fun formatDistance(meters: Double, miles: Boolean): String {
    if (!miles) {
        return if (meters < 1000.0) "${meters.roundToInt()} m" else "${(meters / 10.0).roundToInt() / 100.0} km"
    }
    val feet = meters * 3.28084
    return if (feet < 1000.0) "${feet.roundToInt()} ft" else "${(feet / 528.0).roundToInt() / 10.0} mi"
}

data class Stock(val onHand: Int, val target: Int, val excluded: Boolean = false)

fun readiness(items: List<Stock>): Double {
    val counted = items.filter { !it.excluded && it.target > 0 }
    if (counted.isEmpty()) return 0.0
    return counted.map { minOf(1.0, it.onHand.toDouble() / it.target.toDouble()) }.average()
}

fun noteTitle(title: String, body: String): String {
    val typed = title.trim()
    if (typed.isNotEmpty()) return typed
    return body.split(Regex("\\s+")).filter { it.isNotBlank() }.take(5).joinToString(" ")
}

fun commitNote(previous: String, staged: String, renameSucceeded: Boolean): String =
    if (renameSucceeded) staged else previous

fun bibleReply(excerpt: String?, missingLine: String): String = when {
    excerpt == null -> missingLine
    excerpt.isBlank() -> "No matches."
    else -> excerpt
}

fun bibleShowsChapter(query: String): Boolean = query.isBlank()

data class StorageEntry(
    val name: String,
    val relative: String,
    val directory: Boolean,
    val bytes: Long,
    val modified: Long,
)

fun storageKind(name: String, directory: Boolean): String {
    if (directory) return "folders"
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "pdf", "txt", "md", "markdown", "doc", "docx", "epub", "html", "htm", "csv", "json", "xml", "zim" -> "documents"
        "pmtiles", "mbtiles", "gpx", "kml", "gpkg" -> "maps"
        "png", "jpg", "jpeg", "webp", "gif" -> "pictures"
        "mp3", "m4a", "wav", "ogg", "flac" -> "audio"
        "mp4", "mkv", "webm" -> "video"
        else -> "other"
    }
}

fun filterStorage(entries: List<StorageEntry>, query: String, kind: String): List<StorageEntry> {
    return entries.filter { entry ->
        val kindOk = kind == "all" || storageKind(entry.name, entry.directory) == kind
        val queryOk = query.isBlank() || entry.name.contains(query, ignoreCase = true)
        kindOk && queryOk
    }
}

fun sortStorage(entries: List<StorageEntry>, mode: Int): List<StorageEntry> = when (mode) {
    1 -> entries.sortedByDescending { it.name.lowercase() }
    2 -> entries.sortedByDescending { it.bytes }
    3 -> entries.sortedBy { it.bytes }
    4 -> entries.sortedByDescending { it.modified }
    5 -> entries.sortedBy { it.modified }
    else -> entries.sortedBy { it.name.lowercase() }
}

val BIBLE_BOOKS: List<Pair<String, Int>> = listOf(
    "Genesis" to 50, "Exodus" to 40, "Leviticus" to 27, "Numbers" to 36, "Deuteronomy" to 34,
    "Joshua" to 24, "Judges" to 21, "Ruth" to 4, "1 Samuel" to 31, "2 Samuel" to 24,
    "1 Kings" to 22, "2 Kings" to 25, "1 Chronicles" to 29, "2 Chronicles" to 36, "Ezra" to 10,
    "Nehemiah" to 13, "Esther" to 10, "Job" to 42, "Psalms" to 150, "Proverbs" to 31,
    "Ecclesiastes" to 12, "Song of Solomon" to 8, "Isaiah" to 66, "Jeremiah" to 52, "Lamentations" to 5,
    "Ezekiel" to 48, "Daniel" to 12, "Hosea" to 14, "Joel" to 3, "Amos" to 9,
    "Obadiah" to 1, "Jonah" to 4, "Micah" to 7, "Nahum" to 3, "Habakkuk" to 3,
    "Zephaniah" to 3, "Haggai" to 2, "Zechariah" to 14, "Malachi" to 4, "Matthew" to 28,
    "Mark" to 16, "Luke" to 24, "John" to 21, "Acts" to 28, "Romans" to 16,
    "1 Corinthians" to 16, "2 Corinthians" to 13, "Galatians" to 6, "Ephesians" to 6, "Philippians" to 4,
    "Colossians" to 4, "1 Thessalonians" to 5, "2 Thessalonians" to 3, "1 Timothy" to 6, "2 Timothy" to 4,
    "Titus" to 3, "Philemon" to 1, "Hebrews" to 13, "James" to 5, "1 Peter" to 5,
    "2 Peter" to 3, "1 John" to 5, "2 John" to 1, "3 John" to 1, "Jude" to 1, "Revelation" to 22,
)

fun bibleBookId(name: String): Int = BIBLE_BOOKS.indexOfFirst { it.first == name } + 1

data class StoredNote(val id: String, val title: String, val body: String)

interface NoteFiles {
    fun load(): List<StoredNote>
    fun save(id: String, title: String, body: String)
    fun delete(id: String)
    fun importInto(onText: (String) -> Unit)
}

interface BibleStore {
    fun installed(): Boolean
    fun chapter(book: String, chapter: Int): String
    fun search(query: String): String
    fun download(onStatus: (String) -> Unit): String
    fun excerpt(question: String): String?
}

data class MapRegionChoice(
    val id: String,
    val name: String,
    val west: Double,
    val south: Double,
    val east: Double,
    val north: Double,
)

data class SavedPin(
    val id: String,
    val title: String,
    val notes: String,
    val lat: Double,
    val lon: Double,
    val gps: Boolean,
)


interface LockerFiles {
    fun read(): String
    fun write(text: String)
}
