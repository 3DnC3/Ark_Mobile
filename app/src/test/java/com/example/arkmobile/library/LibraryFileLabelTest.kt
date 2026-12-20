package com.example.arkmobile.library

import com.example.arkmobile.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LibraryFileLabelTest {

    @Test
    fun archiveMetadataSidecarDescribesItsDocument() {
        val meta = File("5 AKpan_text_pdfmeta.json")
        assertTrue(LibraryFileLabel.isMetadataSidecar(meta))
        assertEquals("5 AKpan text", LibraryFileLabel.metadataSubject(meta))
        assertEquals(R.string.library_kind_metadata, LibraryFileLabel.kindRes(meta))
    }

    @Test
    fun compoundJsonSidecarNamesAreRecognized() {
        val nested = File("AKpan.pdf.json")
        assertTrue(LibraryFileLabel.isMetadataSidecar(nested))
        assertEquals("AKpan", LibraryFileLabel.metadataSubject(nested))

        val plainMeta = File("meta.json")
        assertTrue(LibraryFileLabel.isMetadataSidecar(plainMeta))
        assertNull(LibraryFileLabel.metadataSubject(plainMeta))

        val hyphenMeta = File("field-guide-itemmeta.json")
        assertTrue(LibraryFileLabel.isMetadataSidecar(hyphenMeta))
        assertEquals("field guide", LibraryFileLabel.metadataSubject(hyphenMeta))
    }

    @Test
    fun ordinaryDocumentsGetReadableTitlesAndKinds() {
        val pdf = File("Where_There_Is_No_Doctor.pdf")
        val label = LibraryFileLabel.of(pdf)
        assertFalse(LibraryFileLabel.isMetadataSidecar(pdf))
        assertEquals("Where There Is No Doctor", label.title)
        assertNull(label.metadataSubject)
        assertEquals(R.string.library_kind_pdf, label.kindRes)

        val ocrText = File("AKpan_text.pdf")
        assertEquals("AKpan text", LibraryFileLabel.of(ocrText).title)

        val data = File("map_regions.json")
        assertFalse(LibraryFileLabel.isMetadataSidecar(data))
        assertEquals(R.string.library_kind_json, LibraryFileLabel.kindRes(data))
    }

    @Test
    fun searchMatchesReadableTitleAcrossUnderscores() {
        val file = File("Where_There_Is_No_Doctor.pdf")
        assertTrue(LibraryFileQuery.matchesQuery(file, "There Is No Doctor"))
        assertTrue(LibraryFileQuery.matchesQuery(file, "where_there"))
        assertFalse(LibraryFileQuery.matchesQuery(file, "dentist"))
    }
}
