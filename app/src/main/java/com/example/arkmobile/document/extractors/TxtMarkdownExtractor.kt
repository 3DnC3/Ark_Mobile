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
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import java.io.SequenceInputStream

/**
 * Memory-efficient streaming reader for plain text and Markdown.
 */
class TxtMarkdownExtractor : DocumentExtractor {

    override fun supports(fileType: FileType): Boolean {
        return fileType == FileType.TXT || fileType == FileType.MARKDOWN ||
            fileType == FileType.CSV || fileType == FileType.JSON ||
            fileType == FileType.XML || fileType == FileType.YAML
    }

    override suspend fun extract(
        context: Context,
        uri: Uri,
        metadata: DocumentMetadata,
        sink: SectionSink?,
        onProgress: (percent: Int, stage: String) -> Unit,
    ): Result<DocumentContent> = withContext(Dispatchers.IO) {
        val owned = sink ?: SectionSink(null)
        try {
            onProgress(90, "Reading text")
            val raw = context.contentResolver.openInputStream(uri)
                ?: return@withContext Result.failure(
                    ExtractionException("Unable to open text file.", metadata.fileType),
                )
            raw.use { input ->
                val header = FileStreams.readHeader(input, 512)
                if (header.any { it == 0.toByte() }) {
                    return@withContext Result.failure(
                        ExtractionException(
                            "This file contains binary data and cannot be read as text.",
                            metadata.fileType,
                        ),
                    )
                }
                val combined = SequenceInputStream(ByteArrayInputStream(header), input)
                BufferedReader(InputStreamReader(combined, Charsets.UTF_8)).use { reader ->
                    TextSectionExtractor.extract(
                        reader,
                        markdown = metadata.fileType == FileType.MARKDOWN,
                        onSection = owned::emit,
                    )
                }
            }
            if (owned.sectionCount == 0) {
                return@withContext Result.failure(
                    ExtractionException("File is empty or contains no readable text.", metadata.fileType),
                )
            }
            onProgress(100, "Text extracted")
            Result.success(owned.build(metadata))
        } catch (e: ExtractionException) {
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(
                ExtractionException(
                    "Failed to read text: ${e.message ?: "the file is corrupted"}",
                    metadata.fileType,
                    e,
                ),
            )
        } finally {
            if (sink == null) owned.close()
        }
    }
}
