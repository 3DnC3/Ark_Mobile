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
import com.example.arkmobile.importing.FileStreams
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Extracts one PDF page at a time. A content URI is copied to a cache file in 8 KB chunks
 * so [PdfStreamExtractor] can seek through it without holding the PDF in RAM.
 */
class PdfExtractor : DocumentExtractor {

    override fun supports(fileType: FileType): Boolean = fileType == FileType.PDF

    override suspend fun extract(
        context: Context,
        uri: Uri,
        metadata: DocumentMetadata,
        sink: SectionSink?,
        onProgress: (percent: Int, stage: String) -> Unit,
    ): Result<DocumentContent> = withContext(Dispatchers.IO) {
        val owned = sink ?: SectionSink(null)
        var tempFile: File? = null
        try {
            onProgress(88, "Opening PDF")
            val file = localPdf(context, uri).also { (resolved, temporary) ->
                if (temporary) tempFile = resolved
            }.first
            val parsed = PdfStreamExtractor.read(file) { pageNumber, text ->
                onProgress(90, "Page $pageNumber")
                val body = text.ifBlank {
                    "[Page $pageNumber: no extractable text. The page may be a scanned image.]"
                }
                owned.emit(
                    DocumentSection(
                        sectionIndex = pageNumber,
                        heading = "Page $pageNumber",
                        pageNumber = pageNumber,
                        content = body,
                    ),
                )
            }
            if (parsed.isFailure) {
                val reason = parsed.exceptionOrNull()?.message ?: "the file is corrupted"
                return@withContext Result.failure(
                    ExtractionException("Failed to read PDF: $reason", metadata.fileType, parsed.exceptionOrNull()),
                )
            }
            val pageCount = parsed.getOrNull()?.pageCount ?: owned.sectionCount
            onProgress(100, "PDF extracted")
            Result.success(
                owned.build(
                    metadata.copy(customAttributes = mapOf("pageCount" to pageCount.toString())),
                ),
            )
        } catch (e: Exception) {
            Result.failure(
                ExtractionException(
                    "Failed to read PDF: ${e.message ?: "the file is corrupted"}",
                    metadata.fileType,
                    e,
                ),
            )
        } finally {
            tempFile?.delete()
            if (sink == null) owned.close()
        }
    }

    private fun localPdf(context: Context, uri: Uri): Pair<File, Boolean> {
        if (uri.scheme == "file") {
            val path = uri.path
            if (path != null) {
                val file = File(path)
                if (file.isFile) return file to false
            }
        }
        val temp = File.createTempFile("pdf_extract_", ".pdf", context.cacheDir)
        context.contentResolver.openInputStream(uri)?.use { input ->
            temp.outputStream().use { output ->
                FileStreams.copy(input, output)
            }
        } ?: throw ExtractionException("Unable to open PDF.", FileType.PDF)
        return temp to true
    }
}
