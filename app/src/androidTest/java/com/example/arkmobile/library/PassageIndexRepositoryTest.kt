package com.example.arkmobile.library

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PassageIndexRepositoryTest {

    private lateinit var testDir: File
    private lateinit var libraryDir: File
    private lateinit var repository: PassageIndexRepository

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val externalFilesDir = requireNotNull(context.getExternalFilesDir(null))
        testDir = File(externalFilesDir, "test_passages_${UUID.randomUUID()}").apply { mkdirs() }
        libraryDir = File(testDir, "library").apply { mkdirs() }
        repository = PassageIndexRepository(context, libraryDir)
    }

    @After
    fun tearDown() {
        if (::repository.isInitialized) repository.close()
        if (::testDir.isInitialized) testDir.deleteRecursively()
    }

    @Test
    fun moveRetargetsThePassageAndDropsTheOldPath() {
        repository.replace(
            "documents/cook.pdf",
            "cook.pdf",
            listOf(PassageText.Draft("cook.pdf", 4, "Roasting", "Cook red meat until the centre is safe.", 0)),
            100L,
            1000L,
        )
        assertTrue(
            repository.move(
                "documents/cook.pdf",
                "02_DOCUMENTS/03_Food_Cooking/cook.pdf",
                "cook.pdf",
                120L,
                2000L,
            ),
        )
        val hits = repository.search(listOf("cook", "meat"), limit = 5)
        assertEquals(listOf("02_DOCUMENTS/03_Food_Cooking/cook.pdf"), hits.map { it.relativePath })
        assertEquals(4, hits.single().pageNumber)
        assertEquals("Roasting", hits.single().sectionTitle)
        assertTrue(repository.isCurrent("02_DOCUMENTS/03_Food_Cooking/cook.pdf", 120L, 2000L))
        assertFalse(repository.isCurrent("documents/cook.pdf", 100L, 1000L))
        assertFalse(repository.indexedPaths().contains("documents/cook.pdf"))
    }

    @Test
    fun emptyStampIsNotValidPassageEvidence() {
        repository.replace("documents/empty.pdf", "empty.pdf", emptyList(), 100L, 1000L)

        assertEquals(0, repository.passageCount("documents/empty.pdf"))
        assertFalse(repository.isCurrent("documents/empty.pdf", 100L, 1000L))
    }

    @Test
    fun moveRenamesTheFileUsedBySearch() {
        repository.replace(
            "documents/cook.pdf",
            "cook.pdf",
            listOf(PassageText.Draft("cook.pdf", 2, "Filters", "Purify water with a clean filter.", 0)),
            80L,
            800L,
        )
        assertTrue(
            repository.move(
                "documents/cook.pdf",
                "02_DOCUMENTS/03_Food_Cooking/cook (2).pdf",
                "cook (2).pdf",
                80L,
                800L,
            ),
        )
        val hits = repository.search(listOf("purify", "water"), limit = 5)
        assertEquals("cook (2).pdf", hits.single().fileName)
        assertEquals("02_DOCUMENTS/03_Food_Cooking/cook (2).pdf", hits.single().relativePath)
    }

    @Test
    fun moveReplacesAStaleDestination() {
        repository.replace(
            "documents/cook.pdf",
            "cook.pdf",
            listOf(PassageText.Draft("cook.pdf", 4, "Roasting", "Cook red meat until the centre is safe.", 0)),
            100L,
            1000L,
        )
        repository.replace(
            "02_DOCUMENTS/03_Food_Cooking/cook.pdf",
            "cook.pdf",
            listOf(PassageText.Draft("cook.pdf", 1, "Parks", "Red cliffs and cookies near the trail.", 0)),
            50L,
            500L,
        )
        assertTrue(
            repository.move(
                "documents/cook.pdf",
                "02_DOCUMENTS/03_Food_Cooking/cook.pdf",
                "cook.pdf",
                100L,
                1000L,
            ),
        )
        val hits = repository.search(listOf("cook", "meat"), limit = 5)
        assertEquals(listOf("02_DOCUMENTS/03_Food_Cooking/cook.pdf"), hits.map { it.relativePath })
        assertTrue(hits.single().text.contains("red meat"))
        assertTrue(repository.search(listOf("cookies"), limit = 5).isEmpty())
    }
}
