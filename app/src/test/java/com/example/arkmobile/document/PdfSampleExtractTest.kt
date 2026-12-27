package com.example.arkmobile.document

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * PDFBox on a plain JVM test throws because Android Log is not mocked.
 * Robolectric supplies that, and the dependency's glyph assets, so this
 * runs the same text stripper the app uses.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class PdfSampleExtractTest {

    @Test
    fun pdfBoxReadsTheGeneratedPage() {
        PDFBoxResourceLoader.init(RuntimeEnvironment.getApplication())
        val pdf = File.createTempFile("ark-water", ".pdf")
        pdf.writeBytes(pdfBytes("Boil water"))
        try {
            PDDocument.load(pdf).use { document ->
                val text = PDFTextStripper().getText(document)
                assertEquals(1, document.numberOfPages)
                assertTrue(text.contains("Boil water"))
            }
        } finally {
            pdf.delete()
        }
    }

    private fun pdfBytes(text: String): ByteArray {
        val stream = "BT /F1 24 Tf 72 100 Td ($text) Tj ET"
        val objects = listOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 200] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>",
            "<< /Length ${stream.length} >>\nstream\n$stream\nendstream",
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
        )
        val body = StringBuilder("%PDF-1.4\n")
        val offsets = IntArray(objects.size)
        objects.forEachIndexed { index, payload ->
            offsets[index] = body.length
            body.append("${index + 1} 0 obj\n$payload\nendobj\n")
        }
        val xref = body.length
        body.append("xref\n0 ${objects.size + 1}\n")
        body.append("0000000000 65535 f \n")
        offsets.forEach { offset -> body.append("%010d 00000 n \n".format(offset)) }
        body.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return body.toString().toByteArray(Charsets.ISO_8859_1)
    }
}
