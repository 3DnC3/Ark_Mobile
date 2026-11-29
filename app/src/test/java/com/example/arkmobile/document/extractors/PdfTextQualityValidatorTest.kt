package com.example.arkmobile.document.extractors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfTextQualityValidatorTest {
    @Test
    fun acceptsReadableUnicodeText() {
        val result = PdfTextQualityValidator.assess("Dentist: café, зуб, 東京 123")
        assertTrue(result.meaningfulCharacterCount > 0)
        assertFalse(result.isControlHeavy)
    }

    @Test
    fun rejectsControlHeavyOutput() {
        val result = PdfTextQualityValidator.assess("A".repeat(10) + "\u0001".repeat(100))
        assertTrue(result.isControlHeavy)
    }

    @Test
    fun rejectsUnicodeReplacementCharacters() {
        val result = PdfTextQualityValidator.assess("Unreadable \uFFFD mapping")
        assertTrue(result.isUnreadable)
    }

    @Test
    fun allowsOrdinaryLineBreaksAndTabs() {
        val result = PdfTextQualityValidator.assess("Page 1\nDose\t100 mg")
        assertFalse(result.isControlHeavy)
        assertEquals(14L, result.meaningfulCharacterCount)
    }

    @Test
    fun punctuationOnlyAndEmptyPagesHaveNoMeaningfulText() {
        assertEquals(0L, PdfTextQualityValidator.assess("").meaningfulCharacterCount)
        assertEquals(0L, PdfTextQualityValidator.assess("— …").meaningfulCharacterCount)
    }
}
