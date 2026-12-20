package com.example.arkmobile.sqlite

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase as SystemDatabase
import android.database.sqlite.SQLiteOpenHelper as SystemOpenHelper
import io.requery.android.database.sqlite.SQLiteDatabase as BundledDatabase
import io.requery.android.database.sqlite.SQLiteOpenHelper as BundledOpenHelper
import java.io.Closeable
import java.io.File

/**
 * Opens pack files and the library index. Settings and every other app
 * database stay on [android.database.sqlite].
 *
 * The bundled engine is requery sqlite-android, which includes FTS5.
 * [PRAGMA compile_options] is omitted from that build, so FTS5 is detected
 * by creating a temporary virtual table. If the engine fails to load, or a
 * test forces the platform engine, opens use android.database.sqlite and
 * search scans.
 */
internal object SearchSqlite {
    /** Tests set this so a search uses the platform engine. Reset it after the test. */
    @Volatile
    var forceSystem: Boolean = false

    @Volatile
    private var engineBroken: Boolean = false

    @Volatile
    private var ftsProbe: Boolean? = null

    interface Callback {
        fun onCreate(db: SearchDb)
        fun onUpgrade(db: SearchDb, oldVersion: Int, newVersion: Int)
        fun onDowngrade(db: SearchDb, oldVersion: Int, newVersion: Int)
        fun onOpen(db: SearchDb) {}
    }

    interface Helper : Closeable {
        val readableDatabase: SearchDb
        val writableDatabase: SearchDb
    }

    /** True when the bundled engine is loaded and can create an FTS5 table. */
    fun ftsAvailable(): Boolean {
        if (forceSystem || engineBroken) return false
        ftsProbe?.let { return it }
        synchronized(this) {
            if (forceSystem || engineBroken) return false
            ftsProbe?.let { return it }
            val ready = probeFts()
            if (!engineBroken) ftsProbe = ready
            return ready && !engineBroken && !forceSystem
        }
    }

    fun openReadOnly(path: String): SearchDb = open(path, readOnly = true)

    fun openOrCreate(file: File): SearchDb {
        if (!useBundled()) {
            return SearchDb.system(SystemDatabase.openOrCreateDatabase(file, null), ownsConnection = true)
        }
        return try {
            SearchDb.bundled(BundledDatabase.openOrCreateDatabase(file, null), ownsConnection = true)
        } catch (error: Throwable) {
            if (!isLinkFailure(error)) throw error
            markBroken()
            SearchDb.system(SystemDatabase.openOrCreateDatabase(file, null), ownsConnection = true)
        }
    }

    fun openHelper(context: Context, name: String, version: Int, callback: Callback): Helper {
        if (useBundled()) ftsAvailable()
        return if (useBundled()) {
            BundledHelper(context, name, version, callback)
        } else {
            SystemHelper(context, name, version, callback)
        }
    }

    private fun open(path: String, readOnly: Boolean): SearchDb {
        if (!useBundled()) return SearchDb.system(systemOpen(path, readOnly), ownsConnection = true)
        return try {
            val flags = if (readOnly) BundledDatabase.OPEN_READONLY else BundledDatabase.OPEN_READWRITE
            SearchDb.bundled(BundledDatabase.openDatabase(path, null, flags), ownsConnection = true)
        } catch (error: Throwable) {
            if (!isLinkFailure(error)) throw error
            markBroken()
            SearchDb.system(systemOpen(path, readOnly), ownsConnection = true)
        }
    }

    private fun systemOpen(path: String, readOnly: Boolean): SystemDatabase {
        val flags = if (readOnly) SystemDatabase.OPEN_READONLY else SystemDatabase.OPEN_READWRITE
        return SystemDatabase.openDatabase(path, null, flags)
    }

    private fun useBundled(): Boolean = !forceSystem && !engineBroken

    private fun markBroken() {
        engineBroken = true
        ftsProbe = false
    }

    private fun probeFts(): Boolean {
        return try {
            val database = BundledDatabase.create(null)
            try {
                database.execSQL("CREATE VIRTUAL TABLE fts_probe USING fts5(body)")
                true
            } finally {
                database.close()
            }
        } catch (error: Throwable) {
            if (isLinkFailure(error)) {
                markBroken()
                false
            } else if (error is android.database.SQLException &&
                "no such module: fts5" in error.message.orEmpty()
            ) {
                false
            } else {
                throw error
            }
        }
    }

    private fun isLinkFailure(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (current is UnsatisfiedLinkError) return true
            val text = current.message.orEmpty()
            if ("sqlite3x" in text || "libsqlite3x" in text) return true
            current = current.cause
        }
        return false
    }

    private class BundledHelper(
        context: Context,
        name: String,
        version: Int,
        callback: Callback,
    ) : Helper {
        private val helper = object : BundledOpenHelper(context, name, null, version) {
            override fun onCreate(db: BundledDatabase) = callback.onCreate(SearchDb.bundled(db, false))
            override fun onUpgrade(db: BundledDatabase, oldVersion: Int, newVersion: Int) =
                callback.onUpgrade(SearchDb.bundled(db, false), oldVersion, newVersion)
            override fun onDowngrade(db: BundledDatabase, oldVersion: Int, newVersion: Int) =
                callback.onDowngrade(SearchDb.bundled(db, false), oldVersion, newVersion)
            override fun onOpen(db: BundledDatabase) = callback.onOpen(SearchDb.bundled(db, false))
        }

        override val readableDatabase: SearchDb
            get() = SearchDb.bundled(helper.readableDatabase, ownsConnection = false)

        override val writableDatabase: SearchDb
            get() = SearchDb.bundled(helper.writableDatabase, ownsConnection = false)

        override fun close() = helper.close()
    }

    private class SystemHelper(
        context: Context,
        name: String,
        version: Int,
        callback: Callback,
    ) : Helper {
        private val helper = object : SystemOpenHelper(context, name, null, version) {
            override fun onCreate(db: SystemDatabase) = callback.onCreate(SearchDb.system(db, false))
            override fun onUpgrade(db: SystemDatabase, oldVersion: Int, newVersion: Int) =
                callback.onUpgrade(SearchDb.system(db, false), oldVersion, newVersion)
            override fun onDowngrade(db: SystemDatabase, oldVersion: Int, newVersion: Int) =
                callback.onDowngrade(SearchDb.system(db, false), oldVersion, newVersion)
            override fun onOpen(db: SystemDatabase) = callback.onOpen(SearchDb.system(db, false))
        }

        override val readableDatabase: SearchDb
            get() = SearchDb.system(helper.readableDatabase, ownsConnection = false)

        override val writableDatabase: SearchDb
            get() = SearchDb.system(helper.writableDatabase, ownsConnection = false)

        override fun close() = helper.close()
    }
}

/**
 * One connection, either the bundled engine or the platform engine.
 * [ownsConnection] is false when a helper still owns the connection, so
 * [close] does nothing and the helper closes it.
 */
internal class SearchDb private constructor(
    private val bundled: BundledDatabase?,
    private val system: SystemDatabase?,
    private val ownsConnection: Boolean,
) : Closeable {
    val engineName: String = if (bundled != null) "requery" else "android.database.sqlite"

    fun rawQuery(sql: String, args: Array<String>?): Cursor {
        val bundledDb = bundled
        if (bundledDb != null) {
            return if (args == null) bundledDb.rawQuery(sql, null) else bundledDb.rawQuery(sql, args.asObjects())
        }
        return system!!.rawQuery(sql, args)
    }

    fun execSQL(sql: String) {
        bundled?.execSQL(sql) ?: system!!.execSQL(sql)
    }

    fun execSQL(sql: String, args: Array<out Any?>) {
        val bound = args.asObjects()
        val bundledDb = bundled
        if (bundledDb != null) bundledDb.execSQL(sql, bound) else system!!.execSQL(sql, bound)
    }

    fun query(
        table: String,
        columns: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        groupBy: String?,
        having: String?,
        orderBy: String?,
    ): Cursor = query(table, columns, selection, selectionArgs, groupBy, having, orderBy, null)

    fun query(
        table: String,
        columns: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        groupBy: String?,
        having: String?,
        orderBy: String?,
        limit: String?,
    ): Cursor {
        val bundledDb = bundled
        if (bundledDb != null) {
            val args = selectionArgs?.asObjects()
            return if (limit == null) {
                bundledDb.query(table, columns, selection, args, groupBy, having, orderBy)
            } else {
                bundledDb.query(table, columns, selection, args, groupBy, having, orderBy, limit)
            }
        }
        val systemDb = system!!
        return if (limit == null) {
            systemDb.query(table, columns, selection, selectionArgs, groupBy, having, orderBy)
        } else {
            systemDb.query(table, columns, selection, selectionArgs, groupBy, having, orderBy, limit)
        }
    }

    fun insert(table: String, nullColumnHack: String?, values: ContentValues): Long =
        bundled?.insert(table, nullColumnHack, values) ?: system!!.insert(table, nullColumnHack, values)

    fun insertOrThrow(table: String, nullColumnHack: String?, values: ContentValues): Long =
        bundled?.insertOrThrow(table, nullColumnHack, values)
            ?: system!!.insertOrThrow(table, nullColumnHack, values)

    fun insertWithOnConflict(
        table: String,
        nullColumnHack: String?,
        values: ContentValues,
        conflictAlgorithm: Int,
    ): Long = bundled?.insertWithOnConflict(table, nullColumnHack, values, conflictAlgorithm)
        ?: system!!.insertWithOnConflict(table, nullColumnHack, values, conflictAlgorithm)

    fun update(table: String, values: ContentValues, whereClause: String?, whereArgs: Array<String>?): Int =
        bundled?.update(table, values, whereClause, whereArgs)
            ?: system!!.update(table, values, whereClause, whereArgs)

    fun delete(table: String, whereClause: String?, whereArgs: Array<String>?): Int =
        bundled?.delete(table, whereClause, whereArgs) ?: system!!.delete(table, whereClause, whereArgs)

    fun beginTransaction() {
        bundled?.beginTransaction() ?: system!!.beginTransaction()
    }

    fun setTransactionSuccessful() {
        bundled?.setTransactionSuccessful() ?: system!!.setTransactionSuccessful()
    }

    fun endTransaction() {
        bundled?.endTransaction() ?: system!!.endTransaction()
    }

    override fun close() {
        if (!ownsConnection) return
        bundled?.close()
        system?.close()
    }

    private fun Array<out Any?>.asObjects(): Array<Any?> = Array(size) { index -> this[index] }

    companion object {
        const val CONFLICT_REPLACE = 5
        const val CONFLICT_IGNORE = 4

        fun bundled(database: BundledDatabase, ownsConnection: Boolean): SearchDb =
            SearchDb(database, null, ownsConnection)

        fun system(database: SystemDatabase, ownsConnection: Boolean): SearchDb =
            SearchDb(null, database, ownsConnection)
    }
}
