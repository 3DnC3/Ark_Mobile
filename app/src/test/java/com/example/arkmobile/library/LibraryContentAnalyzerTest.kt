package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryContentAnalyzerTest {

    @Test
    fun medicalDocumentIsDetectedFromItsBody() {
        val profile = LibraryContentAnalyzer.analyze("scan.pdf", medicalText(), "pdf")
        assertEquals("02_Medical_Health", profile.categoryId)
        assertEquals("02_Medical_Health", profile.detectedCategoryId)
        assertEquals("medical reference", profile.contentType)
        assertTrue(profile.confidence > 0.5)
        assertTrue(profile.topics.isNotEmpty())
        assertTrue(profile.summary.isNotBlank())
    }

    @Test
    fun cookingDocumentIsDetectedFromItsBody() {
        val profile = LibraryContentAnalyzer.analyze("Based Cooking.zim", cookingText(), "zim")
        assertEquals("03_Food_Cooking", profile.categoryId)
        assertEquals("offline archive", profile.contentType)
    }

    @Test
    fun mixedSubjectsFallBackToOtherInterests() {
        val profile = LibraryContentAnalyzer.analyze(
            "dentist survival.pdf",
            medicalText() + " " + preparednessText(),
            "pdf",
        )
        assertNull(profile.detectedCategoryId)
        assertEquals(LibraryPaths.OTHER_INTERESTS, profile.categoryId)
    }

    @Test
    fun searchTermsKeepARareNameFromTheBody() {
        val profile = LibraryContentAnalyzer.analyze(
            "notes.pdf",
            medicalText() + " The patient was given acetazolamide once.",
            "pdf",
        )
        assertTrue(profile.searchTerms.contains("acetazolamide"))
    }

    @Test
    fun emptyTextStillRecordsThatItWasAnalyzed() {
        val profile = LibraryContentAnalyzer.analyze("x.pdf", "", "pdf")
        assertEquals(listOf("-"), profile.searchTerms)
    }

    @Test
    fun shortFillerHasNoSubject() {
        val profile = LibraryContentAnalyzer.analyze("notes.pdf", filler(8), "pdf")
        assertNull(profile.detectedCategoryId)
        assertEquals(LibraryPaths.OTHER_INTERESTS, profile.categoryId)
    }

    @Test
    fun mapFilesAreMarkedAsMapData() {
        val profile = LibraryContentAnalyzer.analyze("Appalachian Trail.gpx", "trail hiking map", "gpx")
        assertEquals("map data", profile.contentType)
    }

    @Test
    fun metadataTitleIsEnoughToChooseADownloadFolder() {
        assertEquals(
            "02_Medical_Health",
            LibraryContentAnalyzer.classifyMetadata("NHS Medicines.zim", "NHS Medicines A-Z"),
        )
        assertEquals(
            "03_Food_Cooking",
            LibraryContentAnalyzer.classifyMetadata("Based Cooking.zim", "Based Cooking"),
        )
        assertNull(LibraryContentAnalyzer.classifyMetadata("random.zim", "Wikipedia"))
    }

    @Test
    fun everySubjectCategoryHasADisplayLabel() {
        val categories = LibraryPaths.subjectCategories()
        assertEquals(9, categories.size)
        for (category in categories) {
            assertNotBlank(LibraryPaths.labelFor(category))
            assertTrue(category in LibraryPaths.categories)
        }
        assertNull(LibraryPaths.labelFor("09_Review_Unclassified"))
    }

    private fun assertNotBlank(value: String?) {
        assertNotNull(value)
        assertTrue(value!!.isNotBlank())
    }

    private fun medicalText(): String {
        return "The dentist examined each tooth and the teeth for a cavity in the enamel and the gum. " +
            "Dental diagnosis found periodontal disease. Treatment used an antibiotic and medicine. " +
            "Oral hygiene was reviewed with the patient. " + filler(24)
    }

    private fun cookingText(): String {
        return "This cookbook collects a recipe for broth. Add one tablespoon and one teaspoon of flour. " +
            "The ingredient list is for cooking and baking in an oven. " + filler(24)
    }

    private fun preparednessText(): String {
        return "This field manual explains survival in the wilderness. Build a shelter and use a compass " +
            "for navigation and signaling. Carry a ration and a canteen. Practice water purification, " +
            "firecraft, foraging, and evasion. One antibiotic is mentioned beside a short recipe note. " +
            filler(24)
    }

    private fun filler(count: Int): String {
        val bank = listOf(
            "alpha", "bravo", "charlie", "delta", "echo", "foxtrot", "golf", "hotel",
            "india", "juliet", "kilo", "lima", "mike", "november", "oscar", "papa",
        )
        return (0 until count).joinToString(" ") { bank[it % bank.size] }
    }
}
