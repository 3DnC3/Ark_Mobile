package com.example.arkmobile.document.extractors

import android.content.Context
import android.net.Uri
import com.example.arkmobile.document.DocumentContent
import com.example.arkmobile.document.DocumentExtractor
import com.example.arkmobile.document.DocumentMetadata
import com.example.arkmobile.document.ExtractionException
import com.example.arkmobile.document.FileType
import com.example.arkmobile.document.SectionSink
import com.example.arkmobile.importing.FileStreams
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipException

/**
 * Readers for the document formats that are not PDF, DOCX, EPUB, or plain text.
 * Binary packages are read from a file so they are not loaded as one array.
 */
class StructuredDocumentExtractor : DocumentExtractor {

    override fun supports(fileType: FileType): Boolean = fileType in SUPPORTED

    override suspend fun extract(
        context: Context,
        uri: Uri,
        metadata: DocumentMetadata,
        sink: SectionSink?,
        onProgress: (percent: Int, stage: String) -> Unit,
    ): Result<DocumentContent> = withContext(Dispatchers.IO) {
        val owned = sink ?: SectionSink(null)
        var temporary: File? = null
        try {
            onProgress(20, "Reading ${metadata.fileType.displayName}")
            val writer = SectionWriter(owned)
            when (metadata.fileType) {
                FileType.RTF, FileType.CSV, FileType.JSON, FileType.XML -> {
                    val input = context.contentResolver.openInputStream(uri)
                        ?: return@withContext failure(metadata.fileType, "Unable to open this file.")
                    input.use { stream ->
                        when (metadata.fileType) {
                            FileType.RTF -> RtfTextParser.parse(stream, writer)
                            FileType.CSV -> CsvTextParser.parse(stream, writer)
                            FileType.JSON -> JsonTextParser.parse(stream, writer)
                            FileType.XML -> XmlTextParser.parse(stream, writer)
                        }
                    }
                }
                else -> {
                    val local = localFile(context, uri)
                    temporary = local.second
                    when (metadata.fileType) {
                        FileType.ODT -> OdtTextParser.parse(local.first, writer)
                        FileType.ODS -> OdsTextParser.parse(local.first, writer)
                        FileType.XLSX -> XlsxTextParser.parse(local.first, writer)
                        FileType.PPTX -> PptxTextParser.parse(local.first, writer)
                        FileType.DOC -> WordBinaryParser.parse(local.first, writer)
                        FileType.XLS -> ExcelBinaryParser.parse(local.first, writer)
                        FileType.PPT -> PowerPointBinaryParser.parse(local.first, writer)
                        FileType.MOBI -> MobiTextParser.parse(local.first, writer)
                        else -> return@withContext failure(metadata.fileType, "This format has no reader.")
                    }
                }
            }
            if (owned.sectionCount == 0) {
                return@withContext failure(
                    metadata.fileType,
                    "No readable text was found. The original file was kept.",
                )
            }
            onProgress(100, "Text extracted")
            Result.success(owned.build(metadata))
        } catch (e: ExtractionException) {
            Result.failure(e)
        } catch (e: OleFormatException) {
            Result.failure(ExtractionException(e.message ?: "The OLE document could not be read.", metadata.fileType, e))
        } catch (e: ZipException) {
            Result.failure(
                ExtractionException(
                    "This package is not a valid ZIP document. The original file was kept.",
                    metadata.fileType,
                    e,
                ),
            )
        } catch (e: Exception) {
            Result.failure(
                ExtractionException(
                    "Failed to read ${metadata.fileType.displayName}: ${e.message ?: "the file is corrupted"}. The original file was kept.",
                    metadata.fileType,
                    e,
                ),
            )
        } finally {
            temporary?.delete()
            if (sink == null) owned.close()
        }
    }

    private fun localFile(context: Context, uri: Uri): Pair<File, File?> {
        if (uri.scheme == "file") {
            val path = uri.path
            if (!path.isNullOrBlank()) {
                val file = File(path)
                if (file.isFile) return file to null
            }
        }
        val temp = File.createTempFile("ark-read-", ".bin", context.cacheDir)
        context.contentResolver.openInputStream(uri)?.use { input ->
            temp.outputStream().use { output -> FileStreams.copy(input, output) }
        } ?: throw ExtractionException("Unable to open this file.", FileType.UNKNOWN)
        return temp to temp
    }

    private fun failure(type: FileType, message: String): Result<DocumentContent> =
        Result.failure(ExtractionException(message, type))

    private companion object {
        val SUPPORTED = setOf(
            FileType.RTF, FileType.CSV, FileType.JSON, FileType.XML,
            FileType.ODT, FileType.ODS, FileType.XLSX, FileType.PPTX,
            FileType.DOC, FileType.XLS, FileType.PPT, FileType.MOBI,
        )
    }
}
