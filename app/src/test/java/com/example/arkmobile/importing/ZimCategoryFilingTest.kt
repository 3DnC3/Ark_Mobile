package com.example.arkmobile.importing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.io.File

class ZimCategoryFilingTest {

    @Test
    fun explicitCategoryIsKept() {
        val id = ZimCategoryFiling.folderId("02_Medical_Health", "Based Cooking.zim", cookingText())
        assertEquals("02_Medical_Health", id)
    }

    @Test
    fun cookingNameAndCookingArticlesFileAsFood() {
        val id = ZimCategoryFiling.folderId("", "Based Cooking.zim", cookingText())
        assertEquals("03_Food_Cooking", id)
        val root = File("library")
        assertEquals(
            File(File(root, "03_ZIM_ARCHIVES"), "03_Food_Cooking"),
            ImportPlacement.directory(root, id, "zim"),
        )
    }

    @Test
    fun medicinesNameAndMedicalArticlesFileAsMedical() {
        val id = ZimCategoryFiling.folderId("", "NHS Medicines.zim", medicalText())
        assertEquals("02_Medical_Health", id)
        assertEquals("", ZimCategoryFiling.folderId("", "NHS Medicines.zim", filler(40)))
    }

    @Test
    fun aNameWithoutACategoryWordIsFiledFromItsContents() {
        assertEquals("07_Security_Privacy", ZimCategoryFiling.folderId("", "Incognito Cat.zim", privacyText()))
        val root = File("library")
        assertEquals(
            File(File(root, "03_ZIM_ARCHIVES"), "09_Other_Interests"),
            ImportPlacement.directory(root, "", "zim"),
        )
    }

    @Test
    fun emptySampleStaysUnfiled() {
        assertEquals("", ZimCategoryFiling.folderId("", "Based Cooking.zim", ""))
    }

    @Test
    fun reviewIsNeverTheFolder() {
        val id = ZimCategoryFiling.folderId("", "Based Cooking.zim", cookingText())
        assertNotEquals("09_Review_Unclassified", id)
    }

    private fun cookingText(): String {
        return "This cookbook collects a recipe for broth. Add one tablespoon and one teaspoon of flour. " +
            "The ingredient list is for cooking and baking in an oven. " +
            filler(24)
    }

    private fun privacyText(): String {
        return "This guide explains privacy, encryption, and malware. Use a password and a firewall. " +
            "Phishing and cryptography are covered beside the public key and the private key. " +
            filler(24)
    }
}
