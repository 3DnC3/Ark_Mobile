package com.example.arkmobile.document.extractors

import android.content.Context
import android.net.Uri
import com.example.arkmobile.document.DocumentContent
import com.example.arkmobile.document.DocumentExtractor
import com.example.arkmobile.document.DocumentMetadata
import com.example.arkmobile.document.DocumentSection
import com.example.arkmobile.document.ExtractionException
import com.example.arkmobile.document.FileType
import com.example.arkmobile.document.SectionSink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Extracts EPUB spine chapters as sections so library AI indexing/chat can
 * read downloaded EPUB manuals the same way as PDF/DOCX documents.
 */
class EpubExtractor : DocumentExtractor {

    override fun supports(fileType: FileType): Boolean = fileType == FileType.EPUB

    override suspend fun extract(
        context: Context,
        uri: Uri,
        metadata: DocumentMetadata,
        sink: SectionSink?,
        onProgress: (percent: Int, stage: String) -> Unit,
    ): Result<DocumentContent> = withContext(Dispatchers.IO) {
        val owned = sink ?: SectionSink(null)
        try {
            onProgress(30, "Reading EPUB")
            val input = context.contentResolver.openInputStream(uri)
                ?: return@withContext Result.failure(
                    ExtractionException("Unable to open EPUB file.", metadata.fileType),
                )
            val parsed = input.use { EpubBookParser.parse(it) }
            val chapters = parsed.book.chapters
            chapters.forEachIndexed { index, chapter ->
                onProgress(30 + (70 * (index + 1) / chapters.size.coerceAtLeast(1)), "Reading chapter ${index + 1}")
                val bytes = parsed.entries[chapter.href] ?: return@forEachIndexed
                val text = EpubBookParser.chapterText(bytes)
                if (text.isNotBlank()) {
                    owned.emit(
                        DocumentSection(
                            sectionIndex = index,
                            heading = chapter.title,
                            content = text,
                        ),
                    )
                }
            }
            if (owned.sectionCount == 0) {
                return@withContext Result.failure(
                    ExtractionException("File is empty or contains no readable text.", metadata.fileType),
                )
            }
            onProgress(100, "EPUB extracted")
            Result.success(owned.build(metadata))
        } catch (e: ExtractionException) {
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(
                ExtractionException(
                    "Failed to read EPUB: ${e.message ?: "the file is corrupted"}",
                    metadata.fileType,
                    e,
                ),
            )
        } finally {
            if (sink == null) owned.close()
        }
    }
}
