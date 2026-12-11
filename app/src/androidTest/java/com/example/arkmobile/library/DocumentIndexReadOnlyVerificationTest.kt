package com.example.arkmobile.library

import android.database.sqlite.SQLiteDatabase
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DocumentIndexReadOnlyVerificationTest {
    @Test
    fun inspectDentistPdfIndexAndSidecarReadOnly() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val externalFilesDir = requireNotNull(context.getExternalFilesDir(null)) {
            "Application external files directory is unavailable."
        }
        val libraryDir = File(externalFilesDir, "library").canonicalFile
        val databaseFile = File(libraryDir, "databases/document_index.db")
        assumeTrue("Document index database is missing: ${databaseFile.absolutePath}", databaseFile.isFile)

        val row = SQLiteDatabase.openDatabase(
            databaseFile.absolutePath,
            null,
            SQLiteDatabase.OPEN_READONLY,
        ).use { database ->
            database.rawQuery(
                """
                SELECT document_id, relative_path, extraction_status, sidecar_name, extracted_size_bytes
                FROM documents
                WHERE display_name = ? COLLATE NOCASE
                """.trimIndent(),
                arrayOf(DOCUMENT_NAME),
            ).use { cursor ->
                assumeTrue("No index record found for $DOCUMENT_NAME", cursor.moveToFirst())
                val result = IndexRow(
                    documentId = cursor.getString(0),
                    relativePath = cursor.getString(1),
                    extractionStatus = cursor.getString(2),
                    sidecarName = cursor.getString(3),
                    extractedSizeBytes = cursor.getLong(4),
                )
                assertFalse("Multiple index records found for $DOCUMENT_NAME", cursor.moveToNext())
                result
            }
        }

        val parsedId = runCatching { UUID.fromString(row.documentId) }.getOrNull()
        assertTrue("Invalid document UUID: ${row.documentId}", parsedId != null)
        assertEquals("Document ID is not canonical", row.documentId, parsedId.toString())
        val expectedRelativePath = "documents/$DOCUMENT_NAME"
        assertTrue(
            "Expected relative path $expectedRelativePath, actual: ${row.relativePath}",
            row.relativePath.equals(expectedRelativePath, ignoreCase = true),
        )
        assertEquals(
            "Expected extraction status READY, actual: ${row.extractionStatus}",
            "READY",
            row.extractionStatus,
        )
        assertEquals("${row.documentId}.txt", row.sidecarName)

        val sidecarDir = File(libraryDir, "documents/extracted/by-id").canonicalFile
        val sidecar = File(sidecarDir, row.sidecarName).canonicalFile
        val partialSidecar = File(sidecarDir, "${row.documentId}.txt.partial")
        assertEquals("Sidecar escaped its expected directory", sidecarDir, sidecar.parentFile)
        assertTrue("UUID sidecar is missing: ${sidecar.absolutePath}", sidecar.isFile)
        assertTrue("UUID sidecar is empty", sidecar.length() > 0L)
        assertEquals("Sidecar size does not match the index", row.extractedSizeBytes, sidecar.length())

        val excerpt = InputStreamReader(sidecar.inputStream(), StandardCharsets.UTF_8).use { reader ->
            val chars = CharArray(EXCERPT_LENGTH)
            val count = reader.read(chars)
            if (count <= 0) "" else String(chars, 0, count)
        }
        val excerptQuality = assessExcerpt(excerpt)
        val reportableExcerpt = renderExcerpt(excerpt)
        val excerptReport = "sidecar_excerpt=$reportableExcerpt; quality=$excerptQuality"
        Log.i(TAG, excerptReport)
        println(excerptReport)

        assertTrue("Sidecar contains no extracted text", excerpt.isNotBlank())
        assertTrue(
            "Sidecar excerpt is predominantly control characters: $excerptQuality; excerpt=$reportableExcerpt",
            excerptQuality.controlRatio <= MAX_CONTROL_RATIO,
        )
        assertEquals(
            "Sidecar excerpt contains Unicode replacement characters: $reportableExcerpt",
            0,
            excerptQuality.replacementCharacters,
        )
        assertEquals(
            "Sidecar excerpt contains unassigned or private-use characters: $reportableExcerpt",
            0,
            excerptQuality.unassignedOrPrivateUseCharacters,
        )
        assertTrue(
            "Sidecar excerpt has no meaningful readable characters: $reportableExcerpt",
            excerptQuality.meaningfulCharacters > 0,
        )

        val integrityResults = SQLiteDatabase.openDatabase(
            databaseFile.absolutePath,
            null,
            SQLiteDatabase.OPEN_READONLY,
        ).use { database ->
            database.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(cursor.getString(0))
                }
            }
        }
        assertEquals("SQLite integrity_check failed", listOf("ok"), integrityResults)

        val report = """
            document_id=${row.documentId}
            relative_path=${row.relativePath}
            extraction_status=${row.extractionStatus}
            sidecar_name=${row.sidecarName}
            extracted_size_bytes=${row.extractedSizeBytes}
            sidecar_path=${sidecar.absolutePath}
            sidecar_actual_size=${sidecar.length()}
            sidecar_excerpt=$reportableExcerpt
            partial_sidecar_path=${partialSidecar.absolutePath}
            partial_sidecar_exists=${partialSidecar.exists()}
            integrity_check=${integrityResults.joinToString()}
        """.trimIndent()
        Log.i(TAG, report)
        println(report)

    }

    private fun assessExcerpt(text: String): ExcerptQuality {
        var meaningfulCharacters = 0
        var nonWhitespaceCharacters = 0
        var controlCharacters = 0
        var replacementCharacters = 0
        var unassignedOrPrivateUseCharacters = 0
        var offset = 0

        while (offset < text.length) {
            val codePoint = text.codePointAt(offset)
            offset += Character.charCount(codePoint)
            if (Character.isWhitespace(codePoint)) continue

            nonWhitespaceCharacters++
            if (Character.isLetterOrDigit(codePoint)) meaningfulCharacters++
            if (Character.isISOControl(codePoint)) controlCharacters++
            if (codePoint == REPLACEMENT_CHARACTER) replacementCharacters++
            val characterType = Character.getType(codePoint)
            if (
                characterType == Character.UNASSIGNED.toInt() ||
                characterType == Character.PRIVATE_USE.toInt()
            ) {
                unassignedOrPrivateUseCharacters++
            }
        }

        return ExcerptQuality(
            meaningfulCharacters = meaningfulCharacters,
            nonWhitespaceCharacters = nonWhitespaceCharacters,
            controlCharacters = controlCharacters,
            replacementCharacters = replacementCharacters,
            unassignedOrPrivateUseCharacters = unassignedOrPrivateUseCharacters,
        )
    }

    private fun renderExcerpt(text: String): String = buildString {
        var offset = 0
        while (offset < text.length) {
            val codePoint = text.codePointAt(offset)
            offset += Character.charCount(codePoint)
            if (Character.isISOControl(codePoint)) {
                append("<U+")
                append(codePoint.toString(16).uppercase(Locale.ROOT).padStart(4, '0'))
                append('>')
            } else {
                appendCodePoint(codePoint)
            }
        }
    }

    private data class ExcerptQuality(
        val meaningfulCharacters: Int,
        val nonWhitespaceCharacters: Int,
        val controlCharacters: Int,
        val replacementCharacters: Int,
        val unassignedOrPrivateUseCharacters: Int,
    ) {
        val controlRatio: Double
            get() = controlCharacters.toDouble() / nonWhitespaceCharacters.coerceAtLeast(1)
    }

    private data class IndexRow(
        val documentId: String,
        val relativePath: String,
        val extractionStatus: String,
        val sidecarName: String,
        val extractedSizeBytes: Long,
    )

    private companion object {
        const val DOCUMENT_NAME = "Dentist - Part 01.pdf"
        const val EXCERPT_LENGTH = 240
        const val MAX_CONTROL_RATIO = 0.02
        const val REPLACEMENT_CHARACTER = 0xFFFD
        const val TAG = "DocumentIndexReadOnlyTest"
    }
}
