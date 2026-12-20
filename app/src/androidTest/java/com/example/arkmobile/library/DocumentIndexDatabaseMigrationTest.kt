package com.example.arkmobile.library

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DocumentIndexDatabaseMigrationTest {

    private lateinit var root: File
    private lateinit var databaseFile: File

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val external = requireNotNull(context.getExternalFilesDir(null))
        root = File(external, "test_index_migration_${UUID.randomUUID()}").apply { mkdirs() }
        databaseFile = File(root, "databases/${DocumentIndexDatabase.DATABASE_NAME}")
        databaseFile.parentFile?.mkdirs()
    }

    @After
    fun tearDown() {
        if (::root.isInitialized) root.deleteRecursively()
    }

    @Test
    fun migrationStampsPassageVersionOnlyWherePassageEvidenceExists() {
        SQLiteDatabase.openOrCreateDatabase(databaseFile, null).use { db ->
            createDocumentTables(db, includeVersionColumns = false)
            insertDocument(db, "documents/valid.pdf", size = 100, modified = 1000, complete = 1)
            insertDocument(db, "documents/missing.pdf", size = 100, modified = 1000, complete = 1)
            insertDocument(db, "documents/empty.pdf", size = 100, modified = 1000, complete = 1)
            insertDocument(db, "documents/stale.pdf", size = 100, modified = 1000, complete = 1)
            insertDocument(db, "documents/capped.pdf", size = 100, modified = 1000, complete = 0)
            insertDocument(
                db,
                "documents/pending.pdf",
                size = 100,
                modified = 1000,
                status = "PENDING",
                complete = 1,
            )
            insertPassageStamp(db, "documents/valid.pdf", size = 100, modified = 1000, count = 2)
            insertPassage(db, "documents/valid.pdf")
            insertPassage(db, "documents/valid.pdf")
            insertPassageStamp(db, "documents/empty.pdf", size = 100, modified = 1000, count = 0)
            insertPassageStamp(db, "documents/stale.pdf", size = 90, modified = 900, count = 1)
            insertPassage(db, "documents/stale.pdf")
            insertPassageStamp(db, "documents/capped.pdf", size = 100, modified = 1000, count = 1)
            insertPassage(db, "documents/capped.pdf")
            insertPassageStamp(db, "documents/pending.pdf", size = 100, modified = 1000, count = 1)
            insertPassage(db, "documents/pending.pdf")
            db.version = 8
        }

        openDatabase().use { database ->
            val versions = passageVersions(database)
            assertEquals(KnowledgeInventory.PASSAGE_INDEX_VERSION, versions["documents/valid.pdf"])
            assertEquals(0, versions["documents/missing.pdf"])
            assertEquals(0, versions["documents/empty.pdf"])
            assertEquals(0, versions["documents/stale.pdf"])
            assertEquals(KnowledgeInventory.PASSAGE_INDEX_VERSION, versions["documents/capped.pdf"])
            assertEquals(0, versions["documents/pending.pdf"])
            assertEquals(2, passageCount(database, "documents/valid.pdf"))
        }
    }

    @Test
    fun migrationRepairsMisleadingFlagsAndKeepsValidPassageRows() {
        SQLiteDatabase.openOrCreateDatabase(databaseFile, null).use { db ->
            createDocumentTables(db, includeVersionColumns = true)
            insertDocument(
                db,
                "documents/valid.pdf",
                size = 100,
                modified = 1000,
                complete = 1,
                passageVersion = 1,
            )
            insertDocument(
                db,
                "documents/valid_zero.pdf",
                size = 100,
                modified = 1000,
                complete = 1,
                passageVersion = 0,
            )
            insertDocument(
                db,
                "documents/misleading.pdf",
                size = 100,
                modified = 1000,
                complete = 1,
                passageVersion = 1,
            )
            for (path in listOf("documents/valid.pdf", "documents/valid_zero.pdf")) {
                insertPassageStamp(db, path, size = 100, modified = 1000, count = 1)
                insertPassage(db, path)
            }
            db.version = 11
        }

        openDatabase().use { database ->
            val versions = passageVersions(database)
            assertEquals(KnowledgeInventory.PASSAGE_INDEX_VERSION, versions["documents/valid.pdf"])
            assertEquals(
                KnowledgeInventory.PASSAGE_INDEX_VERSION,
                versions["documents/valid_zero.pdf"],
            )
            assertEquals(0, versions["documents/misleading.pdf"])
            assertEquals(1, passageCount(database, "documents/valid.pdf"))
            assertEquals(1, passageCount(database, "documents/valid_zero.pdf"))
        }
    }

    private fun openDatabase(): DocumentIndexDatabase =
        DocumentIndexDatabase(
            InstrumentationRegistry.getInstrumentation().targetContext,
            databaseFile,
        )

    private fun passageVersions(database: DocumentIndexDatabase): Map<String, Int> {
        val versions = LinkedHashMap<String, Int>()
        database.readableDatabase.rawQuery(
            "SELECT ${DocumentIndexDatabase.COL_RELATIVE_PATH}, " +
                "${DocumentIndexDatabase.COL_PASSAGE_INDEX_VERSION} " +
                "FROM ${DocumentIndexDatabase.TABLE_DOCUMENTS}",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) versions[cursor.getString(0)] = cursor.getInt(1)
        }
        return versions
    }

    private fun passageCount(database: DocumentIndexDatabase, path: String): Int =
        database.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM ${DocumentIndexDatabase.TABLE_PASSAGES} " +
                "WHERE ${DocumentIndexDatabase.COL_PASSAGE_PATH} = ?",
            arrayOf(path),
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }

    private fun createDocumentTables(db: SQLiteDatabase, includeVersionColumns: Boolean) {
        db.execSQL(
            """
            CREATE TABLE ${DocumentIndexDatabase.TABLE_DOCUMENTS} (
                ${DocumentIndexDatabase.COL_DOCUMENT_ID} TEXT NOT NULL PRIMARY KEY,
                ${DocumentIndexDatabase.COL_RELATIVE_PATH} TEXT NOT NULL UNIQUE,
                ${DocumentIndexDatabase.COL_DISPLAY_NAME} TEXT NOT NULL,
                ${DocumentIndexDatabase.COL_EXTENSION} TEXT NOT NULL,
                ${DocumentIndexDatabase.COL_MIME_TYPE} TEXT,
                ${DocumentIndexDatabase.COL_SIZE_BYTES} INTEGER NOT NULL,
                ${DocumentIndexDatabase.COL_LAST_MODIFIED_MS} INTEGER NOT NULL,
                ${DocumentIndexDatabase.COL_EXTRACTION_STATUS} TEXT NOT NULL,
                ${DocumentIndexDatabase.COL_SIDECAR_NAME} TEXT NOT NULL UNIQUE,
                ${DocumentIndexDatabase.COL_EXTRACTED_SIZE_BYTES} INTEGER NOT NULL DEFAULT 0,
                ${DocumentIndexDatabase.COL_EXTRACTED_AT_MS} INTEGER,
                ${DocumentIndexDatabase.COL_ERROR_MESSAGE} TEXT,
                ${DocumentIndexDatabase.COL_CONTENT_SHA256} TEXT,
                ${DocumentIndexDatabase.COL_INDEX_COMPLETE} INTEGER NOT NULL DEFAULT 1,
                ${DocumentIndexDatabase.COL_INDEX_NOTE} TEXT
                ${if (includeVersionColumns) {
                    """,
                    ${DocumentIndexDatabase.COL_ADDED_AT_MS} INTEGER NOT NULL DEFAULT 0,
                    ${DocumentIndexDatabase.COL_EXTRACTION_VERSION} INTEGER NOT NULL DEFAULT 0,
                    ${DocumentIndexDatabase.COL_PASSAGE_INDEX_VERSION} INTEGER NOT NULL DEFAULT 0,
                    ${DocumentIndexDatabase.COL_EMBEDDING_VERSION} INTEGER NOT NULL DEFAULT 0,
                    ${DocumentIndexDatabase.COL_LAST_SUCCESS_AT_MS} INTEGER,
                    ${DocumentIndexDatabase.COL_LAST_ERROR} TEXT
                    """.trimIndent()
                } else {
                    ""
                }
                }
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE ${DocumentIndexDatabase.TABLE_PASSAGES} (
                ${DocumentIndexDatabase.COL_PASSAGE_ID} INTEGER PRIMARY KEY AUTOINCREMENT,
                ${DocumentIndexDatabase.COL_PASSAGE_PATH} TEXT NOT NULL,
                ${DocumentIndexDatabase.COL_PASSAGE_FILE_NAME} TEXT NOT NULL,
                ${DocumentIndexDatabase.COL_PASSAGE_PAGE} INTEGER,
                ${DocumentIndexDatabase.COL_PASSAGE_SECTION} TEXT,
                ${DocumentIndexDatabase.COL_PASSAGE_BODY} TEXT NOT NULL,
                ${DocumentIndexDatabase.COL_PASSAGE_ORDINAL} INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE ${DocumentIndexDatabase.TABLE_PASSAGE_FILES} (
                ${DocumentIndexDatabase.COL_PASSAGE_FILE_PATH} TEXT NOT NULL PRIMARY KEY,
                ${DocumentIndexDatabase.COL_PASSAGE_FILE_NAME} TEXT NOT NULL,
                ${DocumentIndexDatabase.COL_PASSAGE_FILE_SIZE} INTEGER NOT NULL,
                ${DocumentIndexDatabase.COL_PASSAGE_FILE_MODIFIED} INTEGER NOT NULL,
                ${DocumentIndexDatabase.COL_PASSAGE_FILE_COUNT} INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE ${DocumentIndexDatabase.TABLE_INDEX_META} (
                key TEXT NOT NULL PRIMARY KEY,
                value TEXT NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            "INSERT INTO ${DocumentIndexDatabase.TABLE_INDEX_META}(key, value) VALUES (?, ?)",
            arrayOf(
                DocumentIndexDatabase.META_PASSAGE_SEARCH,
                DocumentIndexDatabase.PASSAGE_SEARCH_SCAN,
            ),
        )
    }

    private fun insertDocument(
        db: SQLiteDatabase,
        path: String,
        size: Long,
        modified: Long,
        status: String = "READY",
        complete: Int,
        passageVersion: Int = 0,
    ) {
        val name = path.substringAfterLast('/')
        val id = "id-$path"
        val columns = mutableListOf(
            DocumentIndexDatabase.COL_DOCUMENT_ID,
            DocumentIndexDatabase.COL_RELATIVE_PATH,
            DocumentIndexDatabase.COL_DISPLAY_NAME,
            DocumentIndexDatabase.COL_EXTENSION,
            DocumentIndexDatabase.COL_SIZE_BYTES,
            DocumentIndexDatabase.COL_LAST_MODIFIED_MS,
            DocumentIndexDatabase.COL_EXTRACTION_STATUS,
            DocumentIndexDatabase.COL_SIDECAR_NAME,
            DocumentIndexDatabase.COL_INDEX_COMPLETE,
        )
        val values = mutableListOf<Any>(
            id,
            path,
            name,
            "pdf",
            size,
            modified,
            status,
            "$id.txt",
            complete,
        )
        if (passageVersion != 0) {
            columns += DocumentIndexDatabase.COL_PASSAGE_INDEX_VERSION
            values += passageVersion
        }
        db.execSQL(
            "INSERT INTO ${DocumentIndexDatabase.TABLE_DOCUMENTS}" +
                "(${columns.joinToString(",")}) VALUES " +
                "(${List(columns.size) { "?" }.joinToString(",")})",
            values.toTypedArray(),
        )
    }

    private fun insertPassageStamp(
        db: SQLiteDatabase,
        path: String,
        size: Long,
        modified: Long,
        count: Int,
    ) {
        db.execSQL(
            "INSERT INTO ${DocumentIndexDatabase.TABLE_PASSAGE_FILES}" +
                "(${DocumentIndexDatabase.COL_PASSAGE_FILE_PATH}," +
                "${DocumentIndexDatabase.COL_PASSAGE_FILE_NAME}," +
                "${DocumentIndexDatabase.COL_PASSAGE_FILE_SIZE}," +
                "${DocumentIndexDatabase.COL_PASSAGE_FILE_MODIFIED}," +
                "${DocumentIndexDatabase.COL_PASSAGE_FILE_COUNT}) VALUES (?,?,?,?,?)",
            arrayOf<Any>(path, path.substringAfterLast('/'), size, modified, count),
        )
    }

    private fun insertPassage(db: SQLiteDatabase, path: String) {
        db.execSQL(
            "INSERT INTO ${DocumentIndexDatabase.TABLE_PASSAGES}" +
                "(${DocumentIndexDatabase.COL_PASSAGE_PATH}," +
                "${DocumentIndexDatabase.COL_PASSAGE_FILE_NAME}," +
                "${DocumentIndexDatabase.COL_PASSAGE_BODY}," +
                "${DocumentIndexDatabase.COL_PASSAGE_ORDINAL}) VALUES (?,?,?,?)",
            arrayOf<Any>(path, path.substringAfterLast('/'), "stored passage text", 0),
        )
    }
}
