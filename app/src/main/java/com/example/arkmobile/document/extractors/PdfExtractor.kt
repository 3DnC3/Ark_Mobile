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
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.contentstream.operator.OperatorName
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.Writer
import java.util.IdentityHashMap

/**
 * Extracts PDF text with PDFBox, emitting one page section at a time.
 *
 * Content URIs are copied to a private cache file in bounded chunks because PDFBox requires
 * random access. Extracted sections continue to flow through [SectionSink], which owns sidecar
 * writing and preview limits.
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
        val coroutineContext = currentCoroutineContext()
        var tempFile: File? = null
        try {
            coroutineContext.ensureActive()
            onProgress(88, "Opening PDF")
            ensureScratchDirectory(context.cacheDir)
            ensurePdfBoxInitialized(context)
            val file = localPdf(context, uri) { coroutineContext.ensureActive() }
                .also { (resolved, temporary) ->
                    if (temporary) tempFile = resolved
                }
                .first

            coroutineContext.ensureActive()
            val pageCount: Int
            val meaningfulCharacters: Long
            PDDocument.load(
                file,
                MemoryUsageSetting.setupMixed(MAX_MAIN_MEMORY_BYTES)
                    .setTempDir(context.cacheDir),
            ).use { document ->
                coroutineContext.ensureActive()
                pageCount = document.numberOfPages
                var nextPageToEmit = 1
                var meaningfulCount = 0L

                fun emitPage(pageNumber: Int, text: String) {
                    coroutineContext.ensureActive()
                    while (nextPageToEmit < pageNumber) {
                        emitNoTextPage(owned, nextPageToEmit, onProgress) { coroutineContext.ensureActive() }
                        nextPageToEmit += 1
                    }

                    onProgress(90, "Page $pageNumber")
                    coroutineContext.ensureActive()
                    val assessment = PdfTextQualityValidator.assess(text)
                    if (assessment.isUnreadable) {
                        throw ExtractionException(
                            "PDF page $pageNumber contains control or replacement characters that make its text unreadable.",
                            FileType.PDF,
                        )
                    }

                    if (assessment.meaningfulCharacterCount > 0) {
                        meaningfulCount += assessment.meaningfulCharacterCount
                        owned.emit(
                            DocumentSection(
                                sectionIndex = pageNumber,
                                heading = "Page $pageNumber",
                                pageNumber = pageNumber,
                                content = text,
                            ),
                        )
                    } else {
                        emitNoTextPage(owned, pageNumber, onProgress) { coroutineContext.ensureActive() }
                    }
                    nextPageToEmit = pageNumber + 1
                }

                val pageNumbers = IdentityHashMap<COSDictionary, Int>(pageCount)
                document.pages.forEachIndexed { index, page ->
                    pageNumbers[page.cosObject] = index + 1
                }

                val pageWriter = PageBufferWriter { pageNumber, text ->
                    emitPage(pageNumber, text)
                }
                val stripper = object : PDFTextStripper() {
                    private var processedOperators = 0
                    private var processedTextPositions = 0

                    init {
                        setSortByPosition(true)
                    }

                    override fun startPage(page: PDPage) {
                        coroutineContext.ensureActive()
                        val pageNumber = pageNumbers[page.cosObject]
                            ?: throw IOException("PDFBox returned a page outside the document page tree.")
                        pageWriter.beginPage(pageNumber)
                        super.startPage(page)
                    }

                    override fun endPage(page: PDPage) {
                        pageWriter.endPage()
                        super.endPage(page)
                    }

                    override fun processTextPosition(text: TextPosition) {
                        processedTextPositions += 1
                        if (processedTextPositions % TEXT_CANCELLATION_INTERVAL == 0) {
                            coroutineContext.ensureActive()
                        }
                        super.processTextPosition(text)
                    }

                    override fun processOperator(operator: Operator, operands: MutableList<COSBase>?) {
                        processedOperators += 1
                        if (processedOperators % OPERATOR_CANCELLATION_INTERVAL == 0) {
                            coroutineContext.ensureActive()
                        }
                        val normalizedOperands = operands ?: if (operator.name == OperatorName.NEXT_LINE) {
                            mutableListOf()
                        } else {
                            throw IOException(
                                "PDFBox supplied null operands for unexpected operator '" + operator.name + "'.",
                            )
                        }
                        super.processOperator(operator, normalizedOperands)
                    }
                }

                stripper.writeText(document, pageWriter)
                coroutineContext.ensureActive()
                while (nextPageToEmit <= pageCount) {
                    emitNoTextPage(owned, nextPageToEmit, onProgress) { coroutineContext.ensureActive() }
                    nextPageToEmit += 1
                }
                meaningfulCharacters = meaningfulCount
            }

            coroutineContext.ensureActive()
            if (meaningfulCharacters == 0L) {
                return@withContext Result.failure(
                    ExtractionException(
                        "This PDF has no meaningful text layer. OCR is required to extract text from scanned pages.",
                        FileType.PDF,
                    ),
                )
            }

            onProgress(100, "PDF extracted")
            Result.success(
                owned.build(
                    metadata.copy(customAttributes = mapOf("pageCount" to pageCount.toString())),
                ),
            )
        } catch (e: CancellationException) {
            throw e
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

    private fun ensurePdfBoxInitialized(context: Context) {
        synchronized(PDFBoxResourceLoader::class.java) {
            if (!PDFBoxResourceLoader.isReady()) {
                PDFBoxResourceLoader.init(context.applicationContext)
            }
        }
    }

    private fun ensureScratchDirectory(directory: File) {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Unable to create PDFBox scratch directory: $directory")
        }
        if (!directory.canWrite()) {
            throw IOException("PDFBox scratch directory is not writable: $directory")
        }
    }

    private fun emitNoTextPage(
        sink: SectionSink,
        pageNumber: Int,
        onProgress: (percent: Int, stage: String) -> Unit,
        ensureActive: () -> Unit,
    ) {
        onProgress(90, "Page $pageNumber")
        ensureActive()
        sink.emit(
            DocumentSection(
                sectionIndex = pageNumber,
                heading = "Page $pageNumber",
                pageNumber = pageNumber,
                content = "[Page $pageNumber: no extractable text. OCR may be required.]",
            ),
        )
    }

    private fun localPdf(
        context: Context,
        uri: Uri,
        ensureActive: () -> Unit,
    ): Pair<File, Boolean> {
        if (uri.scheme == "file") {
            val path = uri.path
            if (path != null) {
                val file = File(path)
                if (file.isFile) return file to false
            }
        }
        val temp = File.createTempFile("pdf_extract_", ".pdf", context.cacheDir)
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { output ->
                    FileStreams.copy(input, output, onBytes = { ensureActive() })
                }
            } ?: throw ExtractionException("Unable to open PDF.", FileType.PDF)
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
        return temp to true
    }

    private class PageBufferWriter(
        private val onPage: (pageNumber: Int, text: String) -> Unit,
    ) : Writer() {
        private val pageText = StringBuilder()
        private var pageNumber: Int? = null

        fun beginPage(number: Int) {
            pageText.setLength(0)
            pageNumber = number
        }

        fun endPage() {
            val number = pageNumber ?: return
            onPage(number, pageText.toString())
            pageText.setLength(0)
            pageNumber = null
        }

        override fun write(chars: CharArray, offset: Int, length: Int) {
            pageText.append(chars, offset, length)
        }

        override fun flush() = Unit

        override fun close() = Unit
    }

    private companion object {
        const val MAX_MAIN_MEMORY_BYTES = 32L * 1024L * 1024L
        const val OPERATOR_CANCELLATION_INTERVAL = 128
        const val TEXT_CANCELLATION_INTERVAL = 128
    }
}
