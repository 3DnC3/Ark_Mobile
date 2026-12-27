package com.example.arkmobile.document

import android.content.Context
import android.net.Uri
import com.example.arkmobile.document.extractors.DocxExtractor
import com.example.arkmobile.document.extractors.EpubExtractor
import com.example.arkmobile.document.extractors.HtmlExtractor
import com.example.arkmobile.document.extractors.PdfExtractor
import com.example.arkmobile.document.extractors.StructuredDocumentExtractor
import com.example.arkmobile.document.extractors.TxtMarkdownExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Detects a document and routes it to the TXT, PDF, or DOCX reader.
 * Other recognized types fail with an explicit unsupported error.
 */
class DocumentExtractionManager(private val context: Context) {

    private val detector = FileTypeDetector(context)
    private val extractors: List<DocumentExtractor> = listOf(
        TxtMarkdownExtractor(),
        PdfExtractor(),
        DocxExtractor(),
        EpubExtractor(),
        HtmlExtractor(),
        StructuredDocumentExtractor(),
    )

    suspend fun extractDocument(
        uri: Uri,
        sidecar: File? = null,
        onProgress: (percent: Int, stage: String) -> Unit = { _, _ -> },
    ): Result<DocumentContent> = withContext(Dispatchers.IO) {
        val sink = sidecar?.let { file ->
            file.parentFile?.mkdirs()
            SectionSink(file)
        }
        try {
            val uriInfo = detector.queryUriInfo(uri)
            val detectedType = detector.detectFileType(uri)
            val metadata = DocumentMetadata(
                title = uriInfo.displayName.substringBeforeLast('.'),
                fileName = uriInfo.displayName,
                fileType = detectedType,
                fileSizeBytes = uriInfo.sizeBytes,
                uri = uri,
            )
            val extractor = extractors.firstOrNull { it.supports(detectedType) }
            if (extractor == null) {
                return@withContext Result.failure(
                    ExtractionException(
                        unsupportedMessage(detectedType),
                        detectedType,
                    ),
                )
            }
            val extracted = extractor.extract(context, uri, metadata, sink, onProgress)
            if (extracted.isFailure) {
                sidecar?.delete()
            }
            extracted
        } catch (e: kotlinx.coroutines.CancellationException) {
            sidecar?.delete()
            throw e
        } catch (e: Exception) {
            sidecar?.delete()
            Result.failure(
                ExtractionException(
                    "Error reading document: ${e.message ?: "the file is corrupted"}",
                    FileType.UNKNOWN,
                    e,
                ),
            )
        } finally {
            sink?.close()
        }
    }

    private fun unsupportedMessage(type: FileType): String {
        val known = type != FileType.UNKNOWN
        val prefix = if (known) {
            "${type.displayName} does not have a tested reader yet."
        } else {
            "Unsupported or unrecognized document."
        }
        return "$prefix Tested document formats: TXT, Markdown, PDF, DOC, DOCX, RTF, ODT, EPUB, MOBI, HTML, CSV, JSON, XML, XLS, XLSX, ODS, PPT, PPTX, and YAML."
    }
}
