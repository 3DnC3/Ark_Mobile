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
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.Charset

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
            if (metadata.fileSizeBytes > MAX_BYTES) {
                return@withContext Result.failure(
                    ExtractionException("HTML file is too large to extract safely.", metadata.fileType),
                )
            }
            val input = context.contentResolver.openInputStream(uri)
                ?: return@withContext Result.failure(
                    ExtractionException("Unable to open HTML file.", metadata.fileType),
                )
            val html = input.use { stream -> readHtml(stream) }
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

    /** Reads while enforcing the limit, so an oversized page never lands in memory. */
    private fun readHtml(stream: InputStream): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_BYTES) {
                throw ExtractionException("HTML file is too large to extract safely.", FileType.HTML)
            }
            out.write(buffer, 0, read)
        }
        val bytes = out.toByteArray()
        return String(bytes, charsetOf(bytes))
    }

    /** Honors a BOM or the page's declared `<meta charset>`; UTF-8 otherwise. */
    private fun charsetOf(bytes: ByteArray): Charset {
        if (bytes.size >= 2) {
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return Charsets.UTF_16LE
            if (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return Charsets.UTF_16BE
        }
        val head = String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1)
        val name = META_CHARSET.find(head)?.groupValues?.get(1)
            ?: CONTENT_CHARSET.find(head)?.groupValues?.get(1)
            ?: return Charsets.UTF_8
        return runCatching { Charset.forName(name) }.getOrDefault(Charsets.UTF_8)
    }

    private companion object {
        const val MAX_BYTES = 20 * 1024 * 1024
        val META_CHARSET = Regex("""(?is)<meta[^>]+charset\s*=\s*["']?([A-Za-z0-9._:-]+)""")
        val CONTENT_CHARSET = Regex("""(?is)content\s*=\s*["'][^"']*charset\s*=\s*([A-Za-z0-9._:-]+)""")
    }
}
