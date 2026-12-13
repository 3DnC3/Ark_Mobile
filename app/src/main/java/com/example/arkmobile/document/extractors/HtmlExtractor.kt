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
 * Extracts readable text from saved HTML pages for indexing/AI chat:
 * tags and scripts stripped via the EPUB parser's shared HTML cleanup.
 */
class HtmlExtractor : DocumentExtractor {

    override fun supports(fileType: FileType): Boolean = fileType == FileType.HTML

    override suspend fun extract(
        context: Context,
        uri: Uri,
        metadata: DocumentMetadata,
        sink: SectionSink?,
        onProgress: (percent: Int, stage: String) -> Unit,
    ): Result<DocumentContent> = withContext(Dispatchers.IO) {
        val owned = sink ?: SectionSink(null)
        try {
            onProgress(40, "Reading HTML")
            val input = context.contentResolver.openInputStream(uri)
                ?: return@withContext Result.failure(
                    ExtractionException("Unable to open HTML file.", metadata.fileType),
                )
            val html = input.use { stream ->
                val bytes = stream.readBytes()
                if (bytes.size > MAX_BYTES) {
                    throw ExtractionException("HTML file is too large to extract safely.", metadata.fileType)
                }
                String(bytes, Charsets.UTF_8)
            }
            val text = EpubBookParser.stripHtml(html)
            if (text.isBlank()) {
                return@withContext Result.failure(
                    ExtractionException("File is empty or contains no readable text.", metadata.fileType),
                )
            }
            owned.emit(DocumentSection(sectionIndex = 0, heading = metadata.title, content = text))
            onProgress(100, "HTML extracted")
            Result.success(owned.build(metadata))
        } catch (e: ExtractionException) {
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(
                ExtractionException(
                    "Failed to read HTML: ${e.message ?: "the file is corrupted"}",
                    metadata.fileType,
                    e,
                ),
            )
        } finally {
            if (sink == null) owned.close()
        }
    }

    private companion object {
        const val MAX_BYTES = 20 * 1024 * 1024
    }
}
