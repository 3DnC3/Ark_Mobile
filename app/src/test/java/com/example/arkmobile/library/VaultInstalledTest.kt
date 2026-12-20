package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VaultInstalledTest {
    @Test
    fun catalogSlugMarksThePublicationInstalled() {
        assertTrue(
            VaultInstalled.isInstalled(
                publicationId = "afdp_1_undated",
                slug = "afdp-1-2019-06",
                catalogIds = setOf("afdp-1-2019-06"),
                fileNames = emptySet(),
            ),
        )
    }

    @Test
    fun savedEpubNameMarksThePublicationInstalled() {
        assertTrue(
            VaultInstalled.isInstalled(
                publicationId = "fm_3-25-26_2001-07",
                slug = "fm-3-25-26-2001-07",
                epubFileName = "FM_3-25-26_2001-07.epub",
                catalogIds = emptySet(),
                fileNames = setOf("fm_3-25-26_2001-07.epub"),
            ),
        )
    }

    @Test
    fun anotherPublicationStaysUninstalled() {
        assertFalse(
            VaultInstalled.isInstalled(
                publicationId = "afdp_1_undated",
                slug = "afdp-1-2019-06",
                catalogIds = setOf("other-slug"),
                fileNames = setOf("other.epub"),
            ),
        )
    }

    @Test
    fun libraryFileNamesReadsEpubsAndSkipsExtractedSidecars() {
        val root = File(System.getProperty("java.io.tmpdir"), "vault-installed-${System.nanoTime()}")
        val documents = File(root, "02_DOCUMENTS/01_Preparedness_Survival")
        val extracted = File(root, "02_DOCUMENTS/extracted")
        documents.mkdirs()
        extracted.mkdirs()
        File(documents, "afdp_1_undated.epub").writeText("epub")
        File(documents, "afdp_1_undated.epub.partial").writeText("partial")
        File(extracted, "notes.epub").writeText("sidecar")
        try {
            assertEquals(setOf("afdp_1_undated.epub"), VaultInstalled.libraryFileNames(root))
        } finally {
            root.deleteRecursively()
        }
    }
}
