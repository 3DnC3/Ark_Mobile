package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryAnalysisSearchTest {

    @Test
    fun analysisTokenizationHandlesSpecialPunctuation() {
        val tokens = LibraryContentAnalyzer.tokenize("Water purification & filtration: 100% effective!")
        assertTrue(tokens.contains("water"))
        assertTrue(tokens.contains("purification"))
        assertTrue(tokens.contains("filtration"))
        assertTrue(tokens.contains("100"))
    }

    @Test
    fun analysisProducesProfileWithTopicsAndSummary() {
        val text = "Dental hygiene and periodontal disease diagnosis requiring antibiotic medication and treatment. " +
            "Follow up with oral care instructions."
        val profile = LibraryContentAnalyzer.analyze("dental_guide.pdf", text, "pdf")
        assertEquals("02_Medical_Health", profile.categoryId)
        assertTrue(profile.confidence > 0.5)
        assertTrue(profile.topics.isNotEmpty())
        assertNotNull(profile.summary)
    }
}
