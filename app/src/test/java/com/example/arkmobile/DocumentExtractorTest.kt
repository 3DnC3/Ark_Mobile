package com.example.arkmobile

import com.example.arkmobile.document.FileType
import org.junit.Assert.assertEquals
import org.junit.Test

class DocumentExtractorTest {

    @Test
    fun fileTypeFromExtension_identifiesTypesCorrectly() {
        assertEquals(FileType.TXT, FileType.fromExtension("txt"))
        assertEquals(FileType.MARKDOWN, FileType.fromExtension("md"))
        assertEquals(FileType.MARKDOWN, FileType.fromExtension("markdown"))
        assertEquals(FileType.PDF, FileType.fromExtension("pdf"))
        assertEquals(FileType.DOCX, FileType.fromExtension("docx"))
        assertEquals(FileType.DOC, FileType.fromExtension("doc"))
        assertEquals(FileType.HTML, FileType.fromExtension("html"))
        assertEquals(FileType.EPUB, FileType.fromExtension("epub"))
        assertEquals(FileType.ZIM, FileType.fromExtension("zim"))
        assertEquals(FileType.UNKNOWN, FileType.fromExtension("unknown_ext"))
    }
}
