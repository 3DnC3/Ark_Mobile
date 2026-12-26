package com.example.arkmobile.shared.offline

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.StatFs
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.documentfile.provider.DocumentFile
import com.example.arkmobile.shared.launchBackground
import com.example.arkmobile.shared.onUi
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.Volatile
import kotlin.math.atan2
import kotlin.math.sqrt

private class AndroidNotes(private val appContext: Context) : NoteFiles {
    private val dir = File(appContext.filesDir, "notepad").apply { mkdirs() }
    private val index = File(dir, "index.json")
    var importer: (onText: (String) -> Unit) -> Unit = {}

    override fun load(): List<StoredNote> {
        if (!dir.isDirectory) return emptyList()
        val titles = readTitles()
        return dir.listFiles().orEmpty()
            .filter { it.isFile && it.name.endsWith(".txt") && !it.name.endsWith(".tmp") }
            .sortedByDescending { it.lastModified() }
            .map { file ->
                StoredNote(file.name.removeSuffix(".txt"), titles[file.name].orEmpty(), file.readText())
            }
    }

    override fun save(id: String, title: String, body: String) {
        dir.mkdirs()
        val target = File(dir, safe(id) + ".txt")
        val temp = File(dir, target.name + ".tmp")
        temp.writeText(body)
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
        val titles = readTitles()
        titles[target.name] = title
        writeTitles(titles)
    }

    override fun delete(id: String) {
        val name = safe(id) + ".txt"
        File(dir, name).delete()
        val titles = readTitles()
        titles.remove(name)
        writeTitles(titles)
    }

    override fun importInto(onText: (String) -> Unit) {
        importer(onText)
    }

    private fun safe(id: String) = id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifBlank { "note" }

    private fun readTitles(): MutableMap<String, String> {
        if (!index.isFile) return mutableMapOf()
        return runCatching {
            val obj = JSONObject(index.readText())
            obj.keys().asSequence().associateWith { obj.getString(it) }.toMutableMap()
        }.getOrDefault(mutableMapOf())
    }

    private fun writeTitles(titles: Map<String, String>) {
        val obj = JSONObject()
        titles.forEach { (key, value) -> obj.put(key, value) }
        val temp = File(dir, "index.json.tmp")
        temp.writeText(obj.toString())
        if (!temp.renameTo(index)) {
            temp.copyTo(index, overwrite = true)
            temp.delete()
        }
    }
}

private class AndroidBible(private val appContext: Context) : BibleStore {
    private val dir = File(appContext.filesDir, "bible").apply { mkdirs() }
    private val installed = File(dir, "bible.db")
    private val source = File(dir, "web.sqlite.part")
    @Volatile private var stop = false

    override fun installed(): Boolean = installed.isFile && installed.length() >= 1_000_000L

    override fun chapter(book: String, chapter: Int): String {
        if (!installed()) return ""
        val id = bibleBookId(book)
        if (id <= 0) return ""
        return query(
            "SELECT verse, text FROM verses WHERE book=? AND chapter=? ORDER BY verse",
            arrayOf(id.toString(), chapter.toString()),
        ) { cursor ->
            buildString {
                while (cursor.moveToNext()) {
                    append(cursor.getInt(0))
                    append(" ")
                    append(cursor.getString(1))
                    append("\n")
                }
            }.trim()
        }
    }

    override fun search(query: String): String {
        val words = query.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }.distinct().take(6)
        if (!installed() || words.isEmpty()) return ""
        val like = words.joinToString(" AND ") { "text LIKE ?" }
        val args = words.map { "%$it%" }.toTypedArray()
        return query(
            "SELECT books.name, verses.chapter, verses.verse, verses.text FROM verses " +
                "JOIN books ON books.id = verses.book WHERE $like LIMIT 8",
            args,
        ) { cursor ->
            buildString {
                while (cursor.moveToNext()) {
                    append(cursor.getString(0))
                    append(" ")
                    append(cursor.getInt(1))
                    append(":")
                    append(cursor.getInt(2))
                    append(" ")
                    append(cursor.getString(3))
                    append("\n")
                }
            }.trim()
        }
    }

    override fun excerpt(question: String): String? {
        if (!installed()) return null
        return search(question)
    }

    override fun download(onStatus: (String) -> Unit): String {
        stop = false
        val reserve = 40_000_000L
        if (freeBytes() < reserve + com.example.arkmobile.shared.model.DOWNLOAD_HEADROOM_BYTES) {
            return "Not enough free space."
        }
                return try {
            val offset = if (source.isFile) source.length() else 0L
            val conn = open(WEB_BIBLE_URL, offset)
            val code = conn.responseCode
            if (code == 416 && offset > 0L) {
                conn.disconnect()
            } else if (code != 200 && code != 206) {
                conn.disconnect()
                return "The Bible download stopped."
            } else {
                val length = conn.getHeaderField("Content-Length")?.toLongOrNull()
                val full = if (code == 206) offset + (length ?: 0L) else (length ?: reserve)
                if (freeBytes() < full + com.example.arkmobile.shared.model.DOWNLOAD_HEADROOM_BYTES) {
                    conn.disconnect()
                    return "Not enough free space."
                }
                FileOutputStream(source, code == 206).use { output ->
                    conn.inputStream.use { input ->
                        val buffer = ByteArray(256 * 1024)
                        while (!stop) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                    }
                }
                conn.disconnect()
                if (stop) return ""
            }
            val message = installSource()
            onStatus(if (message.isEmpty()) "Ready" else message)
            message
        } catch (error: Exception) {
            if (stop) "" else error.message ?: "The Bible download stopped."
        }
    }

    fun cancel() {
        stop = true
    }

    private fun installSource(): String {
        val src = SQLiteDatabase.openDatabase(source.path, null, SQLiteDatabase.OPEN_READONLY)
        val count = src.rawQuery("SELECT COUNT(*) FROM verses", null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
        if (count < 30_000) {
            src.close()
            source.delete()
            return "The Bible source did not contain enough verses."
        }
        val tmp = File(dir, "bible.db.tmp")
        if (tmp.exists()) tmp.delete()
        val out = SQLiteDatabase.openOrCreateDatabase(tmp, null)
        out.execSQL("CREATE TABLE translations(id TEXT PRIMARY KEY, name TEXT NOT NULL, license TEXT NOT NULL)")
        out.execSQL("CREATE TABLE books(id INTEGER PRIMARY KEY, name TEXT NOT NULL, testament TEXT NOT NULL, chapters INTEGER NOT NULL)")
        out.execSQL("CREATE TABLE verses(id INTEGER PRIMARY KEY, translation TEXT NOT NULL, book INTEGER NOT NULL, chapter INTEGER NOT NULL, verse INTEGER NOT NULL, text TEXT NOT NULL, UNIQUE(translation, book, chapter, verse))")
        out.beginTransaction()
        try {
            out.execSQL("INSERT INTO translations(id, name, license) VALUES ('WEB', 'World English Bible', 'Public domain')")
            BIBLE_BOOKS.forEachIndexed { index, book ->
                val testament = if (index < 39) "OT" else "NT"
                out.execSQL(
                    "INSERT INTO books(id, name, testament, chapters) VALUES (?, ?, ?, ?)",
                    arrayOf<Any>(index + 1, book.first, testament, book.second),
                )
            }
            src.rawQuery("SELECT book_id, chapter, number, text FROM verses ORDER BY book_id, chapter, number", null).use { cursor ->
                val insert = out.compileStatement("INSERT INTO verses(translation, book, chapter, verse, text) VALUES ('WEB', ?, ?, ?, ?)")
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
            src.close()
        }
        runCatching {
            out.execSQL("CREATE VIRTUAL TABLE verses_fts USING fts5(text, content='verses', content_rowid='id')")
            out.execSQL("INSERT INTO verses_fts(verses_fts) VALUES('rebuild')")
        }
        out.close()
        if (installed.exists()) installed.delete()
        if (!tmp.renameTo(installed)) tmp.copyTo(installed, overwrite = true)
        return ""
    }

    private fun <T> query(sql: String, args: Array<String>, read: (android.database.Cursor) -> T): T {
        val db = SQLiteDatabase.openDatabase(installed.path, null, SQLiteDatabase.OPEN_READONLY)
        return db.rawQuery(sql, args).use { cursor -> read(cursor) }.also { db.close() }
    }

    private fun freeBytes(): Long = StatFs(appContext.filesDir.absolutePath).availableBytes

    private fun open(url: String, offset: Long): HttpURLConnection {
        var current = url
        repeat(5) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 30_000
                readTimeout = 60_000
                setRequestProperty("User-Agent", "ArkMobile")
                if (offset > 0L) setRequestProperty("Range", "bytes=$offset-")
            }
            conn.connect()
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val next = conn.getHeaderField("Location")
                conn.disconnect()
                if (next.isNullOrBlank()) return conn
                current = if (next.startsWith("http")) next else URL(URL(current), next).toString()
            } else {
                return conn
            }
        }
        return URL(current).openConnection() as HttpURLConnection
    }
}

private class TiltHolder(context: Context) : SensorEventListener {
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)
        ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    var pitch by mutableFloatStateOf(0f)
    var roll by mutableFloatStateOf(0f)
    val available = sensor != null
    private val gravity = FloatArray(3)
    private var started = false

    fun start() {
        sensor?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() {
        sensors.unregisterListener(this)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        if (!started) {
            event.values.copyInto(gravity, 0, 0, 3)
            started = true
        }
        for (i in 0..2) gravity[i] += 0.12f * (event.values[i] - gravity[i])
        val x = gravity[0]
        val y = gravity[1]
        val z = gravity[2]
        pitch = (atan2(y.toDouble(), sqrt((x * x + z * z).toDouble())) * 180.0 / Math.PI).toFloat()
        roll = (atan2(x.toDouble(), sqrt((y * y + z * z).toDouble())) * 180.0 / Math.PI).toFloat()
    }
}

@Composable
actual fun rememberNoteFiles(): NoteFiles {
    val context = LocalContext.current
    val notes = remember(context) { AndroidNotes(context.applicationContext) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            notes.pending?.invoke(text)
        }
    }
    androidx.compose.runtime.SideEffect {
        notes.importer = { callback ->
            notes.pending = callback
            launcher.launch(arrayOf("text/*", "application/pdf"))
        }
    }
    return notes
}

private var AndroidNotes.pending: ((String) -> Unit)?
    get() = pendingImport
    set(value) { pendingImport = value }

private var pendingImport: ((String) -> Unit)? = null

@Composable
actual fun rememberDisplaySettings(): DisplaySettings {
    val context = LocalContext.current
    return remember(context) {
        val prefs = context.applicationContext.getSharedPreferences("ark_rebuild_prefs", Context.MODE_PRIVATE)
        DisplaySettings(
            prefs.getBoolean("red", false),
            prefs.getFloat("redBrightness", 0.20f),
            prefs.getFloat("screenBrightness", 1f),
        ) { red, redBrightness, screenBrightness ->
            prefs.edit()
                .putBoolean("red", red)
                .putFloat("redBrightness", redBrightness)
                .putFloat("screenBrightness", screenBrightness)
                .apply()
        }
    }
}

@Composable
actual fun rememberBibleStore(): BibleStore {
    val context = LocalContext.current
    return remember(context) { AndroidBible(context.applicationContext) }
}

@Composable
actual fun rememberStorageBrowser(): StorageBrowser {
    val context = LocalContext.current
    val browser = remember(context) { StorageBrowser() }
    val prefs = remember(context) {
        context.applicationContext.getSharedPreferences("ark_rebuild_prefs", Context.MODE_PRIVATE)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(
                uri,
                IntentFlags.read,
            )
            prefs.edit().putString("tree", uri.toString()).apply()
            browser.reload()
        }
    }
    androidx.compose.runtime.SideEffect {
        browser.reloader = { relative -> listStorage(context.applicationContext, prefs, relative) }
        browser.maker = { relative, name ->
            val dir = File(File(context.applicationContext.filesDir, relative), name.trim())
            dir.mkdirs()
        }
        browser.remover = { relative ->
            File(context.applicationContext.filesDir, relative).deleteRecursively()
        }
        browser.allow = { launcher.launch(null) }
    }
    return browser
}

private object IntentFlags {
    const val read = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
}

private fun listStorage(context: Context, prefs: android.content.SharedPreferences, relative: String): List<StorageEntry> {
    val dir = File(context.filesDir, relative)
    val local = dir.listFiles().orEmpty().map { file ->
        StorageEntry(
            name = file.name,
            relative = if (relative.isBlank()) file.name else "$relative/${file.name}",
            directory = file.isDirectory,
            bytes = if (file.isDirectory) 0L else file.length(),
            modified = file.lastModified(),
        )
    }
    if (relative.isNotBlank()) return local.sortedBy { it.name.lowercase() }
    val tree = prefs.getString("tree", null)?.let { Uri.parse(it) } ?: return local.sortedBy { it.name.lowercase() }
    val root = DocumentFile.fromTreeUri(context, tree) ?: return local.sortedBy { it.name.lowercase() }
    val extra = root.listFiles().map { child ->
        StorageEntry(
            name = child.name ?: "item",
            relative = "tree/" + (child.name ?: "item"),
            directory = child.isDirectory,
            bytes = if (child.isDirectory) 0L else child.length(),
            modified = child.lastModified(),
        )
    }
    return (local + extra).sortedBy { it.name.lowercase() }
}

@Composable
actual fun rememberTilt(): TiltReading {
    val context = LocalContext.current
    val holder = remember(context) { TiltHolder(context.applicationContext) }
    DisposableEffect(holder) {
        holder.start()
        onDispose { holder.stop() }
    }
    return TiltReading(holder.pitch, holder.roll, holder.available)
}

@Composable
actual fun rememberDeviceReport(): String {
    val context = LocalContext.current
    return remember(context) {
        val activity = context.getSystemService(android.app.ActivityManager::class.java)
        val memory = android.app.ActivityManager.MemoryInfo()
        activity.getMemoryInfo(memory)
        val ram = memory.totalMem / (1024.0 * 1024.0 * 1024.0)
        val free = StatFs(context.filesDir.absolutePath).availableBytes / (1024.0 * 1024.0 * 1024.0)
        "RAM %.1f GB\nFree %.1f GB".format(ram, free)
    }
}


private class AndroidLocker(context: Context) : LockerFiles {
    private val file = File(File(context.filesDir, "locker").apply { mkdirs() }, "locker.json")
    override fun read(): String = if (file.isFile) file.readText() else ""
    override fun write(text: String) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "locker.json.tmp")
        temp.writeText(text)
        if (!temp.renameTo(file)) {
            temp.copyTo(file, overwrite = true)
            temp.delete()
        }
    }
}

@Composable
actual fun rememberLockerFiles(): LockerFiles {
    val context = LocalContext.current
    return remember(context) { AndroidLocker(context.applicationContext) }
}
