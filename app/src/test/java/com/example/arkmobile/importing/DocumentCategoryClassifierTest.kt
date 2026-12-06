package com.example.arkmobile.importing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentCategoryClassifierTest {

    @Test
    fun dentistDocumentIsMedicalFromItsContents() {
        val category = DocumentCategoryClassifier.classify("Dentist - Part 01.pdf", medicalText())
        assertEquals("02_Medical_Health", category)
    }

    @Test
    fun armySurvivalManualIsPreparednessFromItsContents() {
        val category = DocumentCategoryClassifier.classify(
            "US Army Survival Manual (FM 21-76).pdf",
            preparednessText(),
        )
        assertEquals("01_Preparedness_Survival", category)
    }

    @Test
    fun fileNameAloneCannotSelectACategory() {
        assertNull(DocumentCategoryClassifier.classify("Dentist.pdf", filler(40)))
        assertNull(DocumentCategoryClassifier.classify("US Army Survival Manual.pdf", filler(40)))
        assertTrue(DocumentCategoryClassifier.tokenize("survivalist").none { it == "survival" })
        assertTrue(DocumentCategoryClassifier.tokenize("start").none { it == "art" })
        assertNull(DocumentCategoryClassifier.classify("Dentist.pdf", filler(30) + " survivalist start"))
    }

    @Test
    fun oneBodyKeywordIsNotEnough() {
        assertNull(DocumentCategoryClassifier.classify("Dentist.pdf", filler(30) + " tooth"))
    }

    @Test
    fun veryShortTextStaysUncategorized() {
        assertNull(DocumentCategoryClassifier.classify("Dentist.pdf", "dentist tooth cavity enamel gum medicine"))
        assertTrue(DocumentCategoryClassifier.tokenize("dentist tooth cavity enamel gum medicine").size < DocumentCategoryClassifier.MIN_TOKENS)
    }

    @Test
    fun ambiguousMedicalAndSurvivalContentStaysUncategorized() {
        val text = medicalText() + " " + preparednessText()
        assertNull(DocumentCategoryClassifier.classify("dentist survival.pdf", text))
    }

    @Test
    fun repeatedGenericWordsStayUncategorized() {
        val generic = "page chapter guide book manual "
        assertNull(DocumentCategoryClassifier.classify("manual.pdf", generic.repeat(8) + filler(10)))
    }

    @Test
    fun richMedicalContentWithAGenericFileNameStaysUncategorized() {
        assertNull(DocumentCategoryClassifier.classify("scan.pdf", medicalText()))
    }

    @Test
    fun thresholdsMatchTheApprovedFloors() {
        assertEquals(6, DocumentCategoryClassifier.BODY_CAP)
        assertEquals(4, DocumentCategoryClassifier.MIN_BODY)
        assertEquals(8, DocumentCategoryClassifier.MIN_TOTAL)
        assertEquals(6, DocumentCategoryClassifier.MIN_MARGIN)
        assertEquals(24, DocumentCategoryClassifier.MIN_TOKENS)
    }
}

internal fun medicalText(): String {
    return "The dentist examined each tooth and the teeth for a cavity in the enamel and the gum. " +
        "Dental diagnosis found periodontal disease. Treatment used an antibiotic and medicine. " +
        "Oral hygiene was reviewed with the patient. " + filler(24)
}

internal fun preparednessText(): String {
    return "This field manual explains survival in the wilderness. Build a shelter and use a compass " +
        "for navigation and signaling. Carry a ration and a canteen. Practice water purification, " +
        "firecraft, foraging, and evasion. One antibiotic is mentioned beside a short recipe note. " +
        filler(24)
}

internal fun filler(count: Int): String {
    val bank = listOf(
        "alpha", "bravo", "charlie", "delta", "echo", "foxtrot", "golf", "hotel",
        "india", "juliet", "kilo", "lima", "mike", "november", "oscar", "papa",
    )
    return (0 until count).joinToString(" ") { bank[it % bank.size] }
}
