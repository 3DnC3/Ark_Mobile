package com.example.arkmobile.document.extractors

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.arkmobile.document.DocumentMetadata
import com.example.arkmobile.document.FileType
import com.example.arkmobile.document.SectionSink
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PdfBoxExtractorTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val appContext = instrumentation.targetContext
    private val pdfBoxTestCache = File(appContext.cacheDir, "pdfbox-instrumentation-tests")
    private val extractionContext = object : ContextWrapper(appContext) {
        override fun getCacheDir(): File = pdfBoxTestCache
    }
    private val extractor = PdfExtractor()

    @Before
    fun ensureTestCacheDirectory() {
        if (!pdfBoxTestCache.isDirectory &&
            !pdfBoxTestCache.mkdirs() &&
            !pdfBoxTestCache.isDirectory
        ) {
            throw java.io.IOException("Unable to create PDFBox instrumentation cache directory: $pdfBoxTestCache")
        }
        if (!pdfBoxTestCache.canWrite()) {
            throw java.io.IOException("PDFBox instrumentation cache directory is not writable: $pdfBoxTestCache")
        }
    }

    @Test
    fun extractsOrdinaryTextPdf() {
        val file = generatedPdf("ordinary") { document ->
            addTextPage(document, "Offline dental care instructions.")
        }
        try {
            val result = extract(file)
            assertTrue(result.exceptionOrNull()?.message ?: "PDF extraction failed", result.isSuccess)
            assertTrue(result.getOrThrow().fullText.contains("Offline dental care instructions"))
        } finally {
            file.delete()
        }
    }

    @Test
    fun extractsSingleQuoteTextOperatorWithSyntheticNullOperands() {
        val expectedText = "Quote operator text is extracted."
        val file = generatedPdf("single-quote-operator") { document ->
            val page = PDPage()
            document.addPage(page)

            val resources = PDResources()
            resources.put(COSName.getPDFName("F1"), PDType1Font.HELVETICA)
            page.resources = resources

            val pageStream = PDStream(document)
            pageStream.createOutputStream().use { output ->
                output.write(
                    ("BT\n/F1 12 Tf\n40 700 Td\n(" + expectedText + ") '\nET\n")
                        .toByteArray(Charsets.US_ASCII),
                )
            }
            page.setContents(pageStream)
        }

        try {
            val result = extract(file)
            assertTrue(result.exceptionOrNull()?.message ?: "PDF extraction failed", result.isSuccess)
            val content = result.getOrThrow()
            assertEquals(1, content.sections.size)
            assertEquals(1, content.sections.single().pageNumber)
            assertEquals("Page 1", content.sections.single().heading)
            assertTrue(content.sections.single().content.contains(expectedText))
        } finally {
            file.delete()
        }
    }

    @Test
    fun extractsEmbeddedFontTextAsUnicode() {
        val fontFile = File("/system/fonts/Roboto-Regular.ttf")
        assumeTrue("Android Roboto font is unavailable", fontFile.isFile)
        val file = generatedPdf("embedded-font") { document ->
            val page = PDPage()
            document.addPage(page)
            val font = PDType0Font.load(document, fontFile)
            PDPageContentStream(document, page).use { stream ->
                stream.beginText()
                stream.setFont(font, 12f)
                stream.newLineAtOffset(40f, 700f)
                stream.showText("Embedded font maps to readable Unicode.")
                stream.endText()
            }
        }
        try {
            val result = extract(file)
            assertTrue(result.exceptionOrNull()?.message ?: "PDF extraction failed", result.isSuccess)
            assertTrue(result.getOrThrow().fullText.contains("Embedded font maps to readable Unicode"))
        } finally {
            file.delete()
        }
    }

    @Test
    fun preservesMultiPageBoundariesAndPageNumbers() {
        val file = generatedPdf("multipage") { document ->
            addTextPage(document, "First page body.")
            addTextPage(document, "Second page body.")
            addTextPage(document, "Third page body.")
        }
        try {
            val result = extract(file)
            assertTrue(result.exceptionOrNull()?.message ?: "PDF extraction failed", result.isSuccess)
            val content = result.getOrThrow()
            assertEquals(3, content.sectionCount)
            assertEquals(listOf(1, 2, 3), content.sections.map { it.pageNumber })
            assertTrue(content.sections[0].content.contains("First page body"))
            assertTrue(content.sections[1].content.contains("Second page body"))
            assertTrue(content.sections[2].content.contains("Third page body"))
        } finally {
            file.delete()
        }
    }

    @Test
    fun imageOnlyPdfFailsWithOcrRequiredMessage() {
        val file = generatedPdf("scanned") { document ->
            val page = PDPage()
            document.addPage(page)
            val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.WHITE)
                val image = LosslessFactory.createFromImage(document, bitmap)
                PDPageContentStream(document, page).use { stream ->
                    stream.drawImage(image, 0f, 0f, 16f, 16f)
                }
            } finally {
                bitmap.recycle()
            }
        }
        try {
            val result = extract(file)
            assertTrue("Image-only PDF must fail without OCR", result.isFailure)
            assertTrue(
                result.exceptionOrNull()?.message.orEmpty(),
                result.exceptionOrNull()?.message.orEmpty().contains("OCR is required"),
            )
        } finally {
            file.delete()
        }
    }

    @Test
    fun cancellationDuringPageProcessingPropagatesAsCancellation() {
        val file = generatedPdf("cancel-pages") { document ->
            addTextPage(document, "First page body.")
            addTextPage(document, "Second page body.")
        }
        try {
            lateinit var extractionJob: Job
            var completionCause: Throwable? = null
            runBlocking {
                extractionJob = launch(start = CoroutineStart.LAZY) {
                    val sink = SectionSink(null)
                    try {
                        extractor.extract(
                            context = extractionContext,
                            uri = Uri.fromFile(file),
                            metadata = metadata(file),
                            sink = sink,
                            onProgress = { _, stage ->
                                if (stage == "Page 1") extractionJob.cancel()
                            },
                        )
                    } finally {
                        sink.close()
                    }
                }
                extractionJob.invokeOnCompletion { completionCause = it }
                extractionJob.start()
            }
            assertTrue("Expected page processing cancellation", extractionJob.isCancelled)
            assertTrue(
                "Cancellation must remain a CancellationException, got $completionCause",
                completionCause is CancellationException,
            )
        } finally {
            file.delete()
        }
    }

    @Test
    fun dentistPartOnePdfHasReadableTextWhenPresent() {
        val externalFiles = appContext.getExternalFilesDir(null)
        assumeTrue("App external files directory is unavailable", externalFiles != null)
        val pdf = File(File(File(externalFiles, "library"), "documents"), "Dentist - Part 01.pdf")
        assumeTrue("Dentist - Part 01.pdf is not present in this test library", pdf.isFile)

        val result = extract(pdf)
        assertTrue(result.exceptionOrNull()?.message ?: "PDF extraction failed", result.isSuccess)
        val content = result.getOrThrow()
        assertTrue("No meaningful text was extracted", content.sections.any {
            PdfTextQualityValidator.assess(it.content).meaningfulCharacterCount > 0
        })
        assertFalse("Extracted output is control-heavy", content.sections.any {
            PdfTextQualityValidator.assess(it.content).isControlHeavy
        })
        Log.i(
            "PdfBoxExtractorTest",
            "Dentist PDF extraction passed text-quality assertions; excerpt: " +
                content.fullText.take(240).replace('\n', ' '),
        )
    }

    private fun extract(pdf: File) = runBlocking {
        val sink = SectionSink(null)
        try {
            extractor.extract(
                context = extractionContext,
                uri = Uri.fromFile(pdf),
                metadata = metadata(pdf),
                sink = sink,
            )
        } finally {
            sink.close()
        }
    }

    private fun metadata(pdf: File) = DocumentMetadata(
        title = pdf.nameWithoutExtension,
        fileName = pdf.name,
        fileType = FileType.PDF,
        fileSizeBytes = pdf.length(),
        uri = Uri.fromFile(pdf),
    )

    private fun generatedPdf(name: String, build: (PDDocument) -> Unit): File {
        PDFBoxResourceLoader.init(appContext)
        val file = File.createTempFile("ark-$name-", ".pdf", pdfBoxTestCache)
        try {
            PDDocument().use { document ->
                build(document)
                document.save(file)
            }
        } catch (error: Exception) {
            file.delete()
            throw error
        }
        return file
    }

    private fun addTextPage(document: PDDocument, text: String) {
        val page = PDPage()
        document.addPage(page)
        PDPageContentStream(document, page).use { stream ->
            stream.beginText()
            stream.setFont(PDType1Font.HELVETICA, 12f)
            stream.newLineAtOffset(40f, 700f)
            stream.showText(text)
            stream.endText()
        }
    }
}
