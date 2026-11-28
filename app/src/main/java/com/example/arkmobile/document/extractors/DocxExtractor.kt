package com.example.arkmobile.document.extractors

import android.content.Context
import android.net.Uri
import com.example.arkmobile.document.DocumentContent
import com.example.arkmobile.document.DocumentExtractor
import com.example.arkmobile.document.DocumentMetadata
import com.example.arkmobile.document.ExtractionException
import com.example.arkmobile.document.FileType
import com.example.arkmobile.document.SectionSink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Streams a DOCX package and keeps section text bounded through [SectionSink].
 */
class DocxExtractor : DocumentExtractor {

    override fun supports(fileType: FileType): Boolean = fileType == FileType.DOCX

    override suspend fun extract(
        context: Context,
        uri: Uri,
        metadata: DocumentMetadata,
        sink: SectionSink?,
        onProgress: (percent: Int, stage: String) -> Unit,
    ): Result<DocumentContent> = withContext(Dispatchers.IO) {
        val owned = sink ?: SectionSink(null)
        try {
            onProgress(90, "Reading DOCX")
            val input = context.contentResolver.openInputStream(uri)
                ?: return@withContext Result.failure(
                    ExtractionException("Unable to open DOCX file.", metadata.fileType),
                )
            input.use { stream ->
                val parsed = DocxDocumentParser.parse(stream, owned::emit)
                if (parsed.isFailure) {
                    return@withContext Result.failure(
                        parsed.exceptionOrNull() ?: ExtractionException("Unreadable DOCX.", FileType.DOCX),
                    )
                }
            }
            if (owned.sectionCount == 0) {
                return@withContext Result.failure(
                    ExtractionException("DOCX file contains no readable text.", metadata.fileType),
                )
            }
            onProgress(100, "DOCX extracted")
            Result.success(owned.build(metadata))
        } catch (e: Exception) {
            Result.failure(
                ExtractionException(
                    "Failed to read DOCX: ${e.message ?: "the file is corrupted"}",
                    metadata.fileType,
                    e,
                ),
            )
        } finally {
            if (sink == null) owned.close()
        }
    }
}
