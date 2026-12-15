package com.example.arkmobile.library

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LibraryAnalysisRepositoryTest {

    private lateinit var testDir: File
    private lateinit var libraryDir: File
    private lateinit var repository: LibraryAnalysisRepository

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val externalFilesDir = requireNotNull(context.getExternalFilesDir(null))
        testDir = File(externalFilesDir, "test_analysis_${UUID.randomUUID()}").apply { mkdirs() }
        libraryDir = File(testDir, "library").apply { mkdirs() }
        repository = LibraryAnalysisRepository(
            context = context,
            libraryDir = libraryDir,
        )
    }

    @After
    fun tearDown() {
        if (::repository.isInitialized) {
            repository.close()
        }
        if (::testDir.isInitialized) {
            testDir.deleteRecursively()
        }
    }

    @Test
    fun saveAndFindAnalysisProfile() {
        val profile = LibraryContentProfile(
            categoryId = "02_Medical_Health",
            detectedCategoryId = "02_Medical_Health",
            confidence = 0.85,
            contentType = "medical reference",
            topics = listOf("dentistry", "antibiotic", "treatment"),
            summary = "A comprehensive manual on dental health and antibiotic treatment.",
            wordCount = 500,
        )
        val saved = repository.save("02_DOCUMENTS/02_Medical_Health/dental.pdf", profile)
        assertEquals("02_DOCUMENTS/02_Medical_Health/dental.pdf", saved.relativePath)
        assertEquals("02_Medical_Health", saved.categoryId)
        assertEquals(0, saved.interactionCount)

        val found = repository.find("02_DOCUMENTS/02_Medical_Health/dental.pdf")
        assertNotNull(found)
        assertEquals("02_Medical_Health", found?.categoryId)
        assertEquals(listOf("dentistry", "antibiotic", "treatment"), found?.topics)
    }

    @Test
    fun searchAnalysisMatchesTopicsSummaryAndPath() {
        val medProfile = LibraryContentProfile(
            categoryId = "02_Medical_Health",
            detectedCategoryId = "02_Medical_Health",
            confidence = 0.9,
            contentType = "medical reference",
            topics = listOf("antibiotic", "penicillin", "treatment"),
            summary = "Guide to antibiotic treatments and dosage.",
            wordCount = 400,
        )
        val foodProfile = LibraryContentProfile(
            categoryId = "03_Food_Cooking",
            detectedCategoryId = "03_Food_Cooking",
            confidence = 0.9,
            contentType = "recipe collection",
            topics = listOf("baking", "bread", "yeast"),
            summary = "Recipes for baking fresh bread.",
            wordCount = 300,
        )
        repository.save("02_DOCUMENTS/02_Medical_Health/antibiotics.pdf", medProfile)
        repository.save("02_DOCUMENTS/03_Food_Cooking/baking.pdf", foodProfile)

        val medResults = repository.searchAnalysis(listOf("antibiotic", "treatment"))
        assertEquals(1, medResults.size)
        assertEquals("02_DOCUMENTS/02_Medical_Health/antibiotics.pdf", medResults.first().analysis.relativePath)

        val foodResults = repository.searchAnalysis(listOf("bread", "baking"))
        assertEquals(1, foodResults.size)
        assertEquals("02_DOCUMENTS/03_Food_Cooking/baking.pdf", foodResults.first().analysis.relativePath)
    }

    @Test
    fun interactionRecordingIncrementsCountAndBoostsSearchScore() {
        val profile = LibraryContentProfile(
            categoryId = "01_Preparedness_Survival",
            detectedCategoryId = "01_Preparedness_Survival",
            confidence = 0.8,
            contentType = "field manual",
            topics = listOf("water", "purification", "filter"),
            summary = "Methods for emergency water purification.",
            wordCount = 600,
        )
        val path = "02_DOCUMENTS/01_Preparedness_Survival/water_manual.pdf"
        repository.save(path, profile)

        val initialSearch = repository.searchAnalysis(listOf("water", "purification"))
        val initialScore = initialSearch.first().score

        repository.recordInteractions(listOf(path, path))

        val updated = repository.find(path)
        assertEquals(2, updated?.interactionCount)
        assertTrue((updated?.lastRetrievedAtMs ?: 0L) > 0L)

        val updatedSearch = repository.searchAnalysis(listOf("water", "purification"))
        val boostedScore = updatedSearch.first().score

        assertTrue(boostedScore > initialScore)
    }
}
