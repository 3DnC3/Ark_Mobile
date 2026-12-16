package com.example.arkmobile.pack

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.arkmobile.document.DocumentMetadata
import com.example.arkmobile.document.FileType
import com.example.arkmobile.document.SectionSink
import com.example.arkmobile.document.extractors.PdfExtractor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PackImportPdfTest {
    private val appContext = InstrumentationRegistry.getInstrumentation().targetContext
    private val extractor = PdfExtractor()

    @Test
    fun cleanPdfIsIndexedAndSearchFindsThePage() {
        val file = generatedPdf("clean") { document ->
            val page = PDPage()
            document.addPage(page)
            PDPageContentStream(document, page).use { stream ->
                stream.beginText()
                stream.setFont(PDType1Font.HELVETICA, 12f)
                stream.newLineAtOffset(40f, 700f)
                stream.showText("The sample valve note is a placeholder drill.")
                stream.endText()
            }
        }
        try {
            val content = extract(file).getOrThrow()
            val plan = PackIndexPlan.plan(file.name, content.fullText)
            Log.i(TAG, "clean usable=${plan.usable} score=${plan.score} message=${plan.message} text=${content.fullText.replace('\n', ' ')}")
            assertTrue(plan.usable)
            assertEquals(1, plan.chunks.first().pageNumber)
            val pack = File(appContext.cacheDir, "pack-import-test.sqlite")
            pack.delete()
            val missing = object : PassageEmbedder {
                override fun isInstalled() = false
                override fun embedQuery(text: String): FloatArray? = null
                override fun embedPassage(text: String): FloatArray? = null
            }
            val stored = PackImporter.index(
                packFile = pack,
                embedder = missing,
                documentId = "clean-pdf",
                title = "Sample",
                sourceName = file.name,
                source = file.absolutePath,
                extracted = content.fullText,
            )
            Log.i(TAG, "clean index ${stored.message}")
            assertTrue(stored.indexed)
            assertTrue(stored.message.contains("Not added").not())
            val found = PackSearcher.searchFile(pack, "sample valve note", missing)
            Log.i(TAG, "clean search status=${found.status} top=${found.passages.firstOrNull()?.body}")
            assertTrue(found.passages.first().body.contains("sample valve note"))
            assertEquals(1, found.passages.first().pageNumber)
            assertEquals(PackStatus.KEYWORD_ONLY_NO_EMBEDDER, found.status)
        } finally {
            file.delete()
        }
    }

    @Test
    fun imageOnlyPdfIsNotASuccessfulIndex() {
        val file = generatedPdf("scanned") { document ->
            val page = PDPage()
            document.addPage(page)
            val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.DKGRAY)
            val image = LosslessFactory.createFromImage(document, bitmap)
            PDPageContentStream(document, page).use { stream ->
                stream.drawImage(image, 40f, 400f, 64f, 64f)
            }
        }
        try {
            val result = extract(file)
            val message = result.exceptionOrNull()?.message.orEmpty()
            Log.i(TAG, "scanned success=${result.isSuccess} message=$message")
            assertTrue(result.isFailure)
            assertTrue(message.contains("no meaningful text") || message.contains("OCR"))
            val plan = PackIndexPlan.plan(file.name, "[Page 1: no extractable text. OCR may be required.]")
            assertFalse(plan.usable)
            assertEquals(PackIndexPlan.SCANNED, plan.message)
        } finally {
            file.delete()
        }
    }

    @Test
    fun garbledPdfIsNotASuccessfulIndex() {
        val file = generatedPdf("garbled") { document ->
            val page = PDPage()
            document.addPage(page)
            val resources = PDResources()
            resources.put(COSName.getPDFName("F1"), PDType1Font.HELVETICA)
            page.resources = resources
            val stream = PDStream(document)
            stream.createOutputStream().use { output ->
                output.write(
                    "BT\n/F1 12 Tf\n40 700 Td\n(OK\\001\\001\\001\\001\\001\\001\\001\\001\\001\\001) Tj\nET\n"
                        .toByteArray(Charsets.US_ASCII),
                )
            }
            page.setContents(stream)
        }
        try {
            val result = extract(file)
            val message = result.exceptionOrNull()?.message.orEmpty()
            val text = result.getOrNull()?.fullText.orEmpty()
            val plan = PackIndexPlan.plan(file.name, text.ifBlank { "\u0001".repeat(40) })
            Log.i(TAG, "garbled success=${result.isSuccess} message=$message plan=${plan.message}")
            assertTrue(result.isFailure || !plan.usable)
            if (result.isSuccess) {
                assertFalse(plan.usable)
            }
        } finally {
            file.delete()
        }
    }

    private fun extract(pdf: File) = runBlocking {
        val sink = SectionSink(null)
        try {
            extractor.extract(
                context = appContext,
                uri = Uri.fromFile(pdf),
                metadata = DocumentMetadata(
                    title = pdf.nameWithoutExtension,
                    fileName = pdf.name,
                    fileType = FileType.PDF,
                    fileSizeBytes = pdf.length(),
                    uri = Uri.fromFile(pdf),
                ),
                sink = sink,
            )
        } finally {
            sink.close()
        }
    }

    private fun generatedPdf(name: String, build: (PDDocument) -> Unit): File {
        PDFBoxResourceLoader.init(appContext)
        val file = File.createTempFile("ark-$name-", ".pdf", appContext.cacheDir)
        PDDocument().use { document ->
            build(document)
            document.save(file)
        }
        return file
    }

    private companion object {
        const val TAG = "PackImportPdfTest"
    }
}
