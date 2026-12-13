package com.example.arkmobile.ai.resource

import com.example.arkmobile.library.FileRelationship
import com.example.arkmobile.library.FileRelationshipManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ResourceManagerTest {

    private fun snapshot(
        totalRam: Long = 8_000_000_000L,
        availableRam: Long = 4_000_000_000L,
        lowMemory: Boolean = false,
        batteryPercent: Int = 80,
        charging: Boolean = false,
        powerSave: Boolean = false,
        thermal: Int = 0,
    ) = ResourceSnapshot(
        totalRamBytes = totalRam,
        availableRamBytes = availableRam,
        lowMemory = lowMemory,
        appPssBytes = 500_000_000L,
        batteryPercent = batteryPercent,
        charging = charging,
        powerSaveMode = powerSave,
        thermalStatus = thermal,
        storageAvailableBytes = 40_000_000_000L,
        storageTotalBytes = 128_000_000_000L,
        abi = "arm64-v8a",
        sdkInt = 34,
        cpuCores = 8,
        glEsVersion = "3.2",
    )

    @Test
    fun modeDecisions() {
        assertEquals(OperatingMode.EMERGENCY, ResourcePolicy.decide(snapshot(lowMemory = true)))
        assertEquals(OperatingMode.EMERGENCY, ResourcePolicy.decide(snapshot(availableRam = 700_000_000L)))
        assertEquals(OperatingMode.EMERGENCY, ResourcePolicy.decide(snapshot(thermal = 3)))
        assertEquals(OperatingMode.EMERGENCY, ResourcePolicy.decide(snapshot(batteryPercent = 4)))
        assertEquals(OperatingMode.LOW_MEMORY, ResourcePolicy.decide(snapshot(availableRam = 1_400_000_000L)))
        assertEquals(OperatingMode.LOW_MEMORY, ResourcePolicy.decide(snapshot(thermal = 2)))
        assertEquals(OperatingMode.LOW_MEMORY, ResourcePolicy.decide(snapshot(batteryPercent = 10)))
        assertEquals(OperatingMode.BATTERY_SAVER, ResourcePolicy.decide(snapshot(powerSave = true)))
        assertEquals(OperatingMode.BATTERY_SAVER, ResourcePolicy.decide(snapshot(batteryPercent = 25)))
        assertEquals(
            OperatingMode.PERFORMANCE,
            ResourcePolicy.decide(snapshot(availableRam = 5_500_000_000L, batteryPercent = 90)),
        )
        // Default test snapshot: 50% RAM free, battery 80% → Performance.
        assertEquals(OperatingMode.PERFORMANCE, ResourcePolicy.decide(snapshot()))
        // Mid-range availability lands on Balanced.
        assertEquals(
            OperatingMode.BALANCED,
            ResourcePolicy.decide(snapshot(availableRam = 2_800_000_000L)),
        )
        // Charging overrides battery-based downgrades.
        assertEquals(
            OperatingMode.PERFORMANCE,
            ResourcePolicy.decide(snapshot(batteryPercent = 20, charging = true)),
        )
    }

    @Test
    fun budgetsShrinkUnderPressure() {
        assertEquals(3072, ResourcePolicy.contextTokenBudget(OperatingMode.PERFORMANCE))
        assertEquals(2048, ResourcePolicy.contextTokenBudget(OperatingMode.BATTERY_SAVER))
        assertEquals(1024, ResourcePolicy.contextTokenBudget(OperatingMode.EMERGENCY))
        assertTrue(ResourcePolicy.indexingAllowed(OperatingMode.BALANCED))
        assertFalse(ResourcePolicy.indexingAllowed(OperatingMode.LOW_MEMORY))
        assertFalse(ResourcePolicy.indexingAllowed(OperatingMode.EMERGENCY))
    }

    @Test
    fun compatibilityUsesAvailableMemoryNotJustInstalledRam() {
        val baseline = ModelSelectionManager.profiles.first { it.id == "baseline-4b" }
        val healthy = snapshot(totalRam = 12_000_000_000L, availableRam = 6_500_000_000L)
        assertTrue(ModelSelectionManager.compatibility(healthy, baseline).compatible)

        val constrained = snapshot(availableRam = 1_200_000_000L)
        val result = ModelSelectionManager.compatibility(constrained, baseline)
        assertFalse(result.compatible)
        assertTrue(result.reasons.isNotEmpty())

        val advanced = ModelSelectionManager.profiles.first { it.id == "advanced-8b" }
        assertFalse(ModelSelectionManager.compatibility(healthy, advanced).compatible)
    }

    @Test
    fun recommendationPrefersLargestInstalledCompatible() {
        val healthy = snapshot(totalRam = 12_000_000_000L, availableRam = 6_500_000_000L)
        val installed = setOf("Qwen3-0.6B.litertlm", "qwen3_4b_mixed_int4.litertlm")
        assertEquals("baseline-4b", ModelSelectionManager.recommend(healthy, installed).id)

        val constrained = snapshot(availableRam = 1_000_000_000L, totalRam = 4_000_000_000L)
        val allInstalled = ModelSelectionManager.profiles.mapNotNull { it.fileName }.toSet()
        assertEquals(
            "lightweight-0.6b",
            ModelSelectionManager.recommend(constrained, allInstalled).id,
        )
    }

    @Test
    fun residentEstimateGrowsWithModelAndContext() {
        val small = ModelSelectionManager.profiles.first { it.id == "lightweight-0.6b" }
        val big = ModelSelectionManager.profiles.first { it.id == "baseline-4b" }
        assertTrue(
            ModelSelectionManager.estimateResidentBytes(big, 3072) >
                ModelSelectionManager.estimateResidentBytes(small, 3072),
        )
        assertTrue(
            ModelSelectionManager.estimateResidentBytes(small, 4096) >
                ModelSelectionManager.estimateResidentBytes(small, 1024),
        )
    }

    @Test
    fun relationshipClassification() {
        val root = File(System.getProperty("java.io.tmpdir"), "ark-rel-${System.nanoTime()}")
        try {
            fun file(path: String): File = File(root, path).apply {
                parentFile?.mkdirs()
                createNewFile()
            }
            val sidecar = file("documents/extracted/by-id/abc.txt")
            assertEquals(
                FileRelationship.GENERATED_DERIVATIVE,
                FileRelationshipManager.classify(root, sidecar),
            )
            val partial = file("02_DOCUMENTS/08_General_Reference/book.pdf.partial")
            assertEquals(
                FileRelationship.TEMPORARY,
                FileRelationshipManager.classify(root, partial),
            )
            val db = file("databases/document_index.db")
            assertEquals(
                FileRelationship.INTERNAL_INDEX,
                FileRelationshipManager.classify(root, db),
            )
            val catalog = file("04_CATALOG/library_catalog.json")
            assertEquals(
                FileRelationship.SYSTEM,
                FileRelationshipManager.classify(root, catalog),
            )
            val checksum = file("03_ZIM_ARCHIVES/08_General_Reference/book.zim.sha256")
            assertEquals(
                FileRelationship.SUPPORTING_ATTACHMENT,
                FileRelationshipManager.classify(root, checksum),
            )
            val notes = file("02_DOCUMENTS/06_Nature_Outdoor_Geography/notes.txt")
            assertEquals(
                FileRelationship.PRIMARY_DOCUMENT,
                FileRelationshipManager.classify(root, notes),
            )
            assertTrue(FileRelationshipManager.isPrimary(root, notes))
            assertFalse(FileRelationshipManager.isPrimary(root, sidecar))
        } finally {
            root.deleteRecursively()
        }
    }
}
