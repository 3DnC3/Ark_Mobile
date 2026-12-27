package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RepositoryPacksTest {

    @Test
    fun parsePacksKeepsOnlyZipFilesWithHttpsLinks() {
        val listing = """
            [
              {"name":"Cooking.zip","type":"file","sha":"abc123","size":152724,
               "download_url":"https://raw.githubusercontent.com/3DnC3/Ark_Mobile/master/Repositories/Cooking.zip"},
              {"name":"notes.txt","type":"file","sha":"def","size":10,
               "download_url":"https://raw.githubusercontent.com/3DnC3/Ark_Mobile/master/Repositories/notes.txt"},
              {"name":"Subfolder","type":"dir","sha":"dir","size":0,
               "download_url":null},
              {"name":"Bad.zip","type":"file","sha":"bad","size":1,
               "download_url":"http://example.invalid/Bad.zip"}
            ]
        """.trimIndent()

        val packs = RepositoryPacks.parsePacks(listing)

        assertEquals(1, packs.size)
        assertEquals("Cooking.zip", packs[0].name)
        assertEquals("abc123", packs[0].sha)
        assertEquals(152724L, packs[0].sizeBytes)
        assertEquals(
            "https://raw.githubusercontent.com/3DnC3/Ark_Mobile/master/Repositories/Cooking.zip",
            packs[0].downloadUrl,
        )
    }

    @Test
    fun categoryForMapsPublishedPacksToLibraryFolders() {
        val expected = mapOf(
            "Cooking.zip" to "03_Food_Cooking",
            "Food.zip" to "03_Food_Cooking",
            "Water.zip" to "01_Preparedness_Survival",
            "Emergency Logistics, Documents, and Planning.zip" to "01_Preparedness_Survival",
            "Fire.zip" to "01_Preparedness_Survival",
            "Natural Disasters and Regional Hazards.zip" to "01_Preparedness_Survival",
            "Shelter and Warmth.zip" to "01_Preparedness_Survival",
            "Survival Psychology and Leadership.zip" to "01_Preparedness_Survival",
            "First Aid and Emergency Care.zip" to "02_Medical_Health",
            "Medical and Health.zip" to "02_Medical_Health",
            "Medicines.zip" to "02_Medical_Health",
            "Sanitation, Hygiene, and Waste.zip" to "02_Medical_Health",
            "Navigation.zip" to "06_Nature_Outdoor_Geography",
            "Power and Comms.zip" to "04_Engineering_Technology",
            "Tools, Gear, Knots, and Repairs.zip" to "04_Engineering_Technology",
            "Security and Defense.zip" to "07_Security_Privacy",
        )
        for ((pack, category) in expected) {
            assertEquals(pack, category, RepositoryPacks.categoryFor(pack))
            assertTrue(category in LibraryPaths.categories)
        }
    }

    @Test
    fun categoryForUsesKeywordsForNewPacks() {
        assertEquals("03_Food_Cooking", RepositoryPacks.categoryFor("Food Preservation.zip"))
        assertEquals("02_Medical_Health", RepositoryPacks.categoryFor("Field Medicine.zip"))
        assertEquals("06_Nature_Outdoor_Geography", RepositoryPacks.categoryFor("Outdoor Skills.zip"))
        assertEquals("07_Security_Privacy", RepositoryPacks.categoryFor("Home Security.zip"))
        assertEquals("01_Preparedness_Survival", RepositoryPacks.categoryFor("New Topic.zip"))
    }
}
