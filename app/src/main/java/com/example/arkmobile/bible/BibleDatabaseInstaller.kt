package com.example.arkmobile.bible

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Single owner of the downloaded `bible.db` copy in app storage.
 *
 * The database is no longer bundled in the APK. On first launch
 * [BibleDatabaseWorker] downloads the public-domain World English Bible
 * source from [BIBLE_URL], converts it to the local reader/FTS schema, and
 * atomically installs it as `files/bible/bible.db`.
 *
 * [ensureInstalled] only checks the installed copy; it never performs network
 * I/O and is safe to call from background threads (including the RAG path).
 */
object BibleDatabaseInstaller {

    const val BIBLE_URL =
        "https://github.com/midvash/bible-data/raw/main/versions/en/web/web.sqlite"

    /** Bump when the downloaded format or schema changes so copies refresh. */
    const val DB_VERSION = 2

    private const val DIR_NAME = "bible"
    private const val FILE_NAME = "bible.db"
    private const val TMP_FILE_NAME = "bible.db.tmp"
    private const val SOURCE_FILE_NAME = "web.sqlite.part"
    private const val PREF_NAME = "bible_prefs"
    private const val KEY_VERSION = "db_version"
    private const val MIN_VERSE_COUNT = 30_000
    private const val MIN_DB_BYTES = 1_000_000L
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000

    private data class BibleBook(
        val id: Int,
        val name: String,
        val testament: String,
        val chapters: Int,
    )

    private val BOOKS = listOf(
        BibleBook(1, "Genesis", "OT", 50),
        BibleBook(2, "Exodus", "OT", 40),
        BibleBook(3, "Leviticus", "OT", 27),
        BibleBook(4, "Numbers", "OT", 36),
        BibleBook(5, "Deuteronomy", "OT", 34),
        BibleBook(6, "Joshua", "OT", 24),
        BibleBook(7, "Judges", "OT", 21),
        BibleBook(8, "Ruth", "OT", 4),
        BibleBook(9, "1 Samuel", "OT", 31),
        BibleBook(10, "2 Samuel", "OT", 24),
        BibleBook(11, "1 Kings", "OT", 22),
        BibleBook(12, "2 Kings", "OT", 25),
        BibleBook(13, "1 Chronicles", "OT", 29),
        BibleBook(14, "2 Chronicles", "OT", 36),
        BibleBook(15, "Ezra", "OT", 10),
        BibleBook(16, "Nehemiah", "OT", 13),
        BibleBook(17, "Esther", "OT", 10),
        BibleBook(18, "Job", "OT", 42),
        BibleBook(19, "Psalms", "OT", 150),
        BibleBook(20, "Proverbs", "OT", 31),
        BibleBook(21, "Ecclesiastes", "OT", 12),
        BibleBook(22, "Song of Solomon", "OT", 8),
        BibleBook(23, "Isaiah", "OT", 66),
        BibleBook(24, "Jeremiah", "OT", 52),
        BibleBook(25, "Lamentations", "OT", 5),
        BibleBook(26, "Ezekiel", "OT", 48),
        BibleBook(27, "Daniel", "OT", 12),
        BibleBook(28, "Hosea", "OT", 14),
        BibleBook(29, "Joel", "OT", 3),
        BibleBook(30, "Amos", "OT", 9),
        BibleBook(31, "Obadiah", "OT", 1),
        BibleBook(32, "Jonah", "OT", 4),
        BibleBook(33, "Micah", "OT", 7),
        BibleBook(34, "Nahum", "OT", 3),
        BibleBook(35, "Habakkuk", "OT", 3),
        BibleBook(36, "Zephaniah", "OT", 3),
        BibleBook(37, "Haggai", "OT", 2),
        BibleBook(38, "Zechariah", "OT", 14),
        BibleBook(39, "Malachi", "OT", 4),
        BibleBook(40, "Matthew", "NT", 28),
        BibleBook(41, "Mark", "NT", 16),
        BibleBook(42, "Luke", "NT", 24),
        BibleBook(43, "John", "NT", 21),
        BibleBook(44, "Acts", "NT", 28),
        BibleBook(45, "Romans", "NT", 16),
        BibleBook(46, "1 Corinthians", "NT", 16),
        BibleBook(47, "2 Corinthians", "NT", 13),
        BibleBook(48, "Galatians", "NT", 6),
        BibleBook(49, "Ephesians", "NT", 6),
        BibleBook(50, "Philippians", "NT", 4),
        BibleBook(51, "Colossians", "NT", 4),
        BibleBook(52, "1 Thessalonians", "NT", 5),
        BibleBook(53, "2 Thessalonians", "NT", 3),
        BibleBook(54, "1 Timothy", "NT", 6),
        BibleBook(55, "2 Timothy", "NT", 4),
        BibleBook(56, "Titus", "NT", 3),
        BibleBook(57, "Philemon", "NT", 1),
        BibleBook(58, "Hebrews", "NT", 13),
        BibleBook(59, "James", "NT", 5),
        BibleBook(60, "1 Peter", "NT", 5),
        BibleBook(61, "2 Peter", "NT", 3),
        BibleBook(62, "1 John", "NT", 5),
        BibleBook(63, "2 John", "NT", 1),
        BibleBook(64, "3 John", "NT", 1),
        BibleBook(65, "Jude", "NT", 1),
        BibleBook(66, "Revelation", "NT", 22),
    )

    private val _progress = MutableStateFlow<Int?>(null)
    /** Download percentage while a download is active, or null when idle/indeterminate. */
    val progress: StateFlow<Int?> = _progress.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    /** Set only after the background update gives up; cleared on the next attempt. */
    val error: StateFlow<String?> = _error.asStateFlow()

    private val lock = Any()

    fun databaseFile(context: Context): File =
        File(File(context.applicationContext.filesDir, DIR_NAME), FILE_NAME)

    fun clearError() {
        _error.value = null
    }

    fun recordFailure(message: String) {
        _progress.value = null
        _error.value = message
    }

    /**
     * Returns the installed database when it matches [DB_VERSION]; otherwise
     * null. The caller should enqueue [BibleDatabaseWorker] and wait for the
     * update to finish.
     */
    fun ensureInstalled(context: Context): File? {
        // Do not take [lock]. downloadAndInstall holds it for the whole
        // download and schema build. A check on the main thread, including
        // the startup enqueue, must not wait for that work.
        val appContext = context.applicationContext
        val target = databaseFile(appContext)
        val installedVersion = appContext
            .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_VERSION, -1)
        return if (installedVersion == DB_VERSION &&
            target.isFile &&
            target.length() >= MIN_DB_BYTES
        ) {
            target
        } else {
            null
        }
    }

    fun isInstalled(context: Context): Boolean = ensureInstalled(context) != null

    /**
     * Downloads and installs the WEB database. Must be called off the main
     * thread (the worker uses [Dispatchers.IO] internally).
     */
    suspend fun downloadAndInstall(
        context: Context,
        onProgress: (Int?) -> Unit = {},
    ): File = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val appContext = context.applicationContext
            val target = databaseFile(appContext)
            val dir = target.parentFile
                ?: throw IOException("Bible storage directory is unavailable")
            if (!dir.isDirectory && !dir.mkdirs()) {
                throw IOException("Unable to create Bible storage directory")
            }
            _error.value = null
            _progress.value = null
            val sourceTmp = File(dir, SOURCE_FILE_NAME)
            val tmp = File(dir, TMP_FILE_NAME)
            cleanup(sourceTmp, tmp)
            try {
                downloadSource(sourceTmp) { percent ->
                    _progress.value = percent
                    onProgress(percent)
                }
                transformToLocalSchema(sourceTmp, tmp)
                publish(tmp, target)
                appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putInt(KEY_VERSION, DB_VERSION)
                    .commit()
                target
            } catch (error: Exception) {
                cleanup(sourceTmp, tmp)
                throw error
            } finally {
                _progress.value = null
                onProgress(null)
                cleanup(sourceTmp, tmp)
            }
        }
    }

    private fun cleanup(vararg files: File) {
        files.forEach { file ->
            runCatching {
                if (file.exists()) file.delete()
                File(file.path + "-journal").delete()
                File(file.path + "-wal").delete()
                File(file.path + "-shm").delete()
            }
        }
    }

    private fun downloadSource(destination: File, onProgress: (Int?) -> Unit) {
        val connection = (URL(BIBLE_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "ArkMobile-Bible-Updater")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IOException("Bible download failed (HTTP $code)")
            }
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                destination.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    var lastPercent = -1
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read
                        if (total > 0L) {
                            val percent = ((written * 100L) / total).toInt().coerceIn(0, 100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                    if (total > 0L && written != total) {
                        throw IOException("Incomplete Bible download ($written of $total bytes)")
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun transformToLocalSchema(source: File, targetTmp: File) {
        val src = SQLiteDatabase.openDatabase(
            source.path,
            null,
            SQLiteDatabase.OPEN_READONLY,
        )
        var dst: SQLiteDatabase? = null
        try {
            val sourceCount = DatabaseCount.verses(src)
            if (sourceCount < MIN_VERSE_COUNT) {
                throw IOException("Bible source contains too few verses ($sourceCount)")
            }
            if (targetTmp.exists() && !targetTmp.delete()) {
                throw IOException("Unable to clear temporary Bible database")
            }
            val out = SQLiteDatabase.openOrCreateDatabase(targetTmp, null)
            dst = out
            out.execSQL(
                "CREATE TABLE translations(" +
                    "id TEXT PRIMARY KEY, name TEXT NOT NULL, license TEXT NOT NULL)",
            )
            out.execSQL(
                "CREATE TABLE books(" +
                    "id INTEGER PRIMARY KEY, name TEXT NOT NULL, " +
                    "testament TEXT NOT NULL, chapters INTEGER NOT NULL)",
            )
            out.execSQL(
                "CREATE TABLE verses(" +
                    "id INTEGER PRIMARY KEY, translation TEXT NOT NULL, " +
                    "book INTEGER NOT NULL, chapter INTEGER NOT NULL, " +
                    "verse INTEGER NOT NULL, text TEXT NOT NULL, " +
                    "UNIQUE(translation, book, chapter, verse))",
            )
            out.execSQL(
                "CREATE INDEX idx_verses_ref ON verses(translation, book, chapter, verse)",
            )
            out.beginTransaction()
            try {
                out.execSQL(
                    "INSERT INTO translations(id, name, license) " +
                        "VALUES ('WEB', 'World English Bible', 'Public domain')",
                )
                BOOKS.forEach { book ->
                    out.execSQL(
                        "INSERT INTO books(id, name, testament, chapters) VALUES (?, ?, ?, ?)",
                        arrayOf<Any>(book.id, book.name, book.testament, book.chapters),
                    )
                }
                src.rawQuery(
                    "SELECT book_id, chapter, number, text FROM verses " +
                        "ORDER BY book_id, chapter, number",
                    null,
                ).use { cursor ->
                    val insert = out.compileStatement(
                        "INSERT INTO verses(translation, book, chapter, verse, text) " +
                            "VALUES ('WEB', ?, ?, ?, ?)",
                    )
                    while (cursor.moveToNext()) {
                        insert.clearBindings()
                        insert.bindLong(1, cursor.getLong(0))
                        insert.bindLong(2, cursor.getLong(1))
                        insert.bindLong(3, cursor.getLong(2))
                        insert.bindString(4, cursor.getString(3))
                        insert.executeInsert()
                    }
                }
                out.setTransactionSuccessful()
            } finally {
                out.endTransaction()
            }
            // FTS5 may not be compiled into older system SQLite builds; the
            // reader and RAG fall back to LIKE / skip FTS in that case.
            val ftsReady = runCatching {
                out.execSQL(
                    "CREATE VIRTUAL TABLE verses_fts USING fts5(" +
                        "text, content='verses', content_rowid='id')",
                )
                out.execSQL("INSERT INTO verses_fts(verses_fts) VALUES('rebuild')")
            }.onFailure { error ->
                Timber.w(error, "bible: FTS5 unavailable; using fallback search")
            }.isSuccess
            if (!ftsReady) {
                runCatching { out.execSQL("DROP TABLE IF EXISTS verses_fts") }
            } else {
                runCatching { out.execSQL("ANALYZE") }
            }
            val installedCount = DatabaseCount.verses(out)
            if (installedCount != sourceCount) {
                throw IOException(
                    "Bible install verification failed ($installedCount of $sourceCount verses)",
                )
            }
        } finally {
            src.close()
            dst?.close()
        }
    }

    private fun publish(tmp: File, target: File) {
        try {
            Files.move(
                tmp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: Exception) {
            if (target.exists() && !target.delete()) {
                throw IOException("Unable to replace existing Bible database")
            }
            if (!tmp.renameTo(target)) {
                throw IOException("Unable to publish Bible database")
            }
        }
    }

    private object DatabaseCount {
        fun verses(db: SQLiteDatabase): Long {
            db.rawQuery("SELECT COUNT(*) FROM verses", null).use { cursor ->
                return if (cursor.moveToFirst()) cursor.getLong(0) else 0L
            }
        }
    }
}
