package com.example.arkmobile.bible

import android.content.Context
import timber.log.Timber
import java.io.File

/**
 * Single owner of the packaged `bible.db` copy in app storage.
 *
 * [BibleActivity] and the RAG retriever used to copy the asset with
 * slightly different policies: the activity tracked an asset version while
 * the retriever only checked that the file existed. After an asset bump the
 * retriever could keep serving a stale database, and two callers running at
 * once could both write `bible.db.tmp` and race the final rename.
 *
 * All installs now go through [ensureInstalled], which is serialized,
 * versioned and atomic (write the temp file, then rename it into place).
 * Callers should invoke it off the main thread, e.g.
 * `withContext(Dispatchers.IO) { BibleDatabaseInstaller.ensureInstalled(context) }`.
 */
object BibleDatabaseInstaller {

    private const val ASSET_NAME = "bible.db"
    private const val DIR_NAME = "bible"
    private const val FILE_NAME = "bible.db"
    private const val PREF_NAME = "bible_prefs"
    private const val KEY_VERSION = "db_version"

    /** Bump together with the bundled asset so installed copies refresh. */
    private const val ASSET_VERSION = 1

    private val lock = Any()

    fun databaseFile(context: Context): File =
        File(File(context.applicationContext.filesDir, DIR_NAME), FILE_NAME)

    /**
     * Returns the installed database, copying the bundled asset when it is
     * missing, empty, or from a different [ASSET_VERSION]. Returns null only
     * when no usable copy could be produced.
     */
    fun ensureInstalled(context: Context): File? = synchronized(lock) {
        val appContext = context.applicationContext
        val target = databaseFile(appContext)
        val prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val installedVersion = prefs.getInt(KEY_VERSION, -1)
        if (target.isFile && target.length() > 0L && installedVersion == ASSET_VERSION) {
            return@synchronized target
        }

        val dir = target.parentFile
        if (dir == null || (!dir.isDirectory && !dir.mkdirs())) {
            Timber.w("bible: unable to create database directory %s", dir)
            return@synchronized target.takeIf { it.isFile && it.length() > 0L }
        }

        val tmp = File(dir, "$FILE_NAME.tmp")
        try {
            appContext.assets.open(ASSET_NAME).use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            }
            if (target.exists() && !target.delete()) {
                Timber.w("bible: unable to replace existing database %s", target)
                tmp.delete()
                return@synchronized target.takeIf { it.isFile && it.length() > 0L }
            }
            if (!tmp.renameTo(target)) {
                Timber.w("bible: unable to publish database %s", target)
                tmp.delete()
                return@synchronized target.takeIf { it.isFile && it.length() > 0L }
            }
            prefs.edit().putInt(KEY_VERSION, ASSET_VERSION).apply()
            target
        } catch (error: Exception) {
            Timber.w(error, "bible: unable to install bundled database")
            tmp.delete()
            target.takeIf { it.isFile && it.length() > 0L }
        }
    }
}
