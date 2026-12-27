package com.example.arkmobile.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LiteRtChatCatalogTest {

    private val gib = LiteRtChatCatalog.GIB

    @Test
    fun catalogPinsThePublishedLitertFiles() {
        val ids = LiteRtChatCatalog.models.map { it.id }
        assertEquals(
            listOf(
                "qwen3-0.6b",
                "gemma-4-e2b",
                "gemma-4-e4b",
                "qwen2-vl-2b",
                "qwen3-8b-int4",
                "qwen3-8b-int8",
            ),
            ids,
        )
        LiteRtChatCatalog.models.forEach { model ->
            assertTrue(model.fileName.endsWith(".litertlm"))
            assertTrue(model.exactBytes > 0L)
            assertTrue(model.downloadUrl.contains("/resolve/"))
            assertFalse(model.downloadUrl.contains("/resolve/main/"))
            assertTrue(model.minimumFreeRamBytes < model.comfortableFreeRamBytes)
            assertTrue(model.comfortableFreeRamBytes > model.exactBytes / 2L)
        }
        assertEquals(613_722_264L, LiteRtChatCatalog.defaultModel.exactBytes)
        assertEquals("2.48 GB", LiteRtChatCatalog.sizeLabel(LiteRtChatCatalog.byId("gemma-4-e2b").exactBytes))
        assertEquals("3.49 GB", LiteRtChatCatalog.sizeLabel(LiteRtChatCatalog.byId("gemma-4-e4b").exactBytes))
        assertEquals("1.78 GB", LiteRtChatCatalog.sizeLabel(LiteRtChatCatalog.byId("qwen2-vl-2b").exactBytes))
        assertEquals("4.89 GB", LiteRtChatCatalog.sizeLabel(LiteRtChatCatalog.byId("qwen3-8b-int4").exactBytes))
        assertEquals("8.31 GB", LiteRtChatCatalog.sizeLabel(LiteRtChatCatalog.byId("qwen3-8b-int8").exactBytes))
        assertTrue(LiteRtChatCatalog.byId("qwen2-vl-2b").specialist)
        assertEquals("qwen2-vl-2b", LiteRtChatCatalog.visionModel().id)
        assertFalse(LiteRtChatCatalog.primaryModels().any { it.specialist })
        assertEquals(5, LiteRtChatCatalog.primaryModels().size)
        assertFalse(LiteRtChatCatalog.byId("qwen3-8b-int4").acceptsImages)
        assertTrue(LiteRtChatCatalog.byId("gemma-4-e4b").acceptsImages)
    }

    @Test
    fun ramTierUsesTheLowerSafeStep() {
        assertEquals(0, LiteRtChatCatalog.ramTierGb(0L))
        assertEquals(0, LiteRtChatCatalog.ramTierGb(5L * gib))
        assertEquals(6, LiteRtChatCatalog.ramTierGb(6L * gib))
        assertEquals(6, LiteRtChatCatalog.ramTierGb(7L * gib))
        assertEquals(8, LiteRtChatCatalog.ramTierGb((7.5 * gib).toLong()))
        assertEquals(8, LiteRtChatCatalog.ramTierGb(8L * gib))
        assertEquals(8, LiteRtChatCatalog.ramTierGb(11L * gib))
        assertEquals(12, LiteRtChatCatalog.ramTierGb((11.5 * gib).toLong()))
        assertEquals(16, LiteRtChatCatalog.ramTierGb(16L * gib))
        assertEquals(16, LiteRtChatCatalog.ramTierGb(20L * gib))
        assertEquals(24, LiteRtChatCatalog.ramTierGb((23.5 * gib).toLong()))
    }

    @Test
    fun recommendationFollowsTierThenFreeMemory() {
        val plenty = 20L * gib
        assertEquals("qwen3-0.6b", LiteRtChatCatalog.recommend(4L * gib, plenty, lowMemory = false).id)
        assertEquals("gemma-4-e2b", LiteRtChatCatalog.recommend(6L * gib, plenty, lowMemory = false).id)
        assertEquals("gemma-4-e4b", LiteRtChatCatalog.recommend(8L * gib, plenty, lowMemory = false).id)
        assertEquals("gemma-4-e4b", LiteRtChatCatalog.recommend(12L * gib, plenty, lowMemory = false).id)
        assertEquals("qwen3-8b-int4", LiteRtChatCatalog.recommend(16L * gib, plenty, lowMemory = false).id)
        assertEquals("qwen3-8b-int8", LiteRtChatCatalog.recommend(24L * gib, plenty, lowMemory = false).id)
        assertEquals("qwen3-0.6b", LiteRtChatCatalog.recommend(16L * gib, 3L * gib, lowMemory = false).id)
        assertEquals("qwen3-0.6b", LiteRtChatCatalog.recommend(24L * gib, plenty, lowMemory = true).id)
        assertFalse(LiteRtChatCatalog.recommend(12L * gib, plenty, lowMemory = false).specialist)
    }

    @Test
    fun bestFitStaysOnThePhoneTier() {
        assertEquals("qwen3-0.6b", LiteRtChatCatalog.bestFit(4L * gib).id)
        assertEquals("gemma-4-e2b", LiteRtChatCatalog.bestFit(6L * gib).id)
        assertEquals("gemma-4-e4b", LiteRtChatCatalog.bestFit(8L * gib).id)
        assertEquals("qwen3-8b-int4", LiteRtChatCatalog.bestFit(16L * gib).id)
        assertNotEquals(
            LiteRtChatCatalog.recommend(8L * gib, 2L * gib, lowMemory = false).id,
            LiteRtChatCatalog.bestFit(8L * gib).id,
        )
    }

    @Test
    fun loadStopsOnlyBelowTheCrashFloor() {
        val e2b = LiteRtChatCatalog.byId("gemma-4-e2b")
        assertNull(LiteRtChatCatalog.blockReason(e2b, 0L, lowMemory = false))
        assertNull(LiteRtChatCatalog.blockReason(e2b, 3L * gib, lowMemory = false))
        assertTrue(LiteRtChatCatalog.memoryWarning(e2b, 3L * gib, lowMemory = false)!!.contains("free"))
        assertTrue(LiteRtChatCatalog.blockReason(e2b, 2L * gib, lowMemory = false)!!.contains("stopped"))
        assertTrue(LiteRtChatCatalog.blockReason(e2b, 3L * gib, lowMemory = true)!!.contains("stopped"))
        val vision = LiteRtChatCatalog.visionModel()
        assertTrue(LiteRtChatCatalog.blockReason(vision, 2L * gib, lowMemory = false)!!.contains("stopped"))
        assertNull(LiteRtChatCatalog.blockReason(vision, 3L * gib, lowMemory = false))
        assertTrue(LiteRtChatCatalog.memoryWarning(vision, 3L * gib, lowMemory = false)!!.contains("free"))
    }

    @Test
    fun visionCompanionIsSharedAndOptional() {
        assertEquals(
            LiteRtChatCatalog.VisionCompatibility.EXPERIMENTAL,
            LiteRtChatCatalog.visionCompatibility(6L * gib),
        )
        assertEquals(
            LiteRtChatCatalog.VisionCompatibility.EXPERIMENTAL,
            LiteRtChatCatalog.visionCompatibility(4L * gib),
        )
        assertEquals(
            LiteRtChatCatalog.VisionCompatibility.RECOMMENDED,
            LiteRtChatCatalog.visionCompatibility((7.5 * gib).toLong()),
        )
        assertEquals(
            LiteRtChatCatalog.VisionCompatibility.RECOMMENDED,
            LiteRtChatCatalog.visionCompatibility(12L * gib),
        )
        assertEquals(
            LiteRtChatCatalog.VisionCompatibility.RECOMMENDED,
            LiteRtChatCatalog.visionCompatibility(24L * gib),
        )
        assertTrue(VisionCompanion.controlsVisible(installed = true, enabled = true))
        assertFalse(VisionCompanion.controlsVisible(installed = true, enabled = false))
        assertFalse(VisionCompanion.controlsVisible(installed = false, enabled = true))
        assertTrue(
            VisionCompanion.shouldOffer(
                finishedIsPrimary = true,
                verifiedPrimaryCountBefore = 0,
                offerAnswered = false,
            ),
        )
        assertFalse(
            VisionCompanion.shouldOffer(
                finishedIsPrimary = true,
                verifiedPrimaryCountBefore = 1,
                offerAnswered = false,
            ),
        )
        assertFalse(
            VisionCompanion.shouldOffer(
                finishedIsPrimary = false,
                verifiedPrimaryCountBefore = 0,
                offerAnswered = false,
            ),
        )
        assertFalse(
            VisionCompanion.shouldOffer(
                finishedIsPrimary = true,
                verifiedPrimaryCountBefore = 0,
                offerAnswered = true,
            ),
        )
        val report = VisionCompanion.analysisRequest("What is this plant?")
        assertTrue(report.contains("Identified objects"))
        assertTrue(report.contains(VisionCompanion.UNCERTAINTY))
        val context = VisionCompanion.analysisContext("What is this plant?", "Leaf with serrated edges.")
        assertTrue(context.contains("Leaf with serrated edges."))
        assertTrue(context.contains(VisionCompanion.UNCERTAINTY))
        assertTrue(context.contains("What is this plant?"))
        assertEquals(
            "Question: hi",
            VisionCompanion.appendToPrompt("Question: hi", null),
        )
        assertTrue(VisionCompanion.appendToPrompt("Question: hi", context).contains(context))
    }

    @Test
    fun registryAcceptsThePinnedLengthAndAChecksumRow() {
        val dir = File(System.getProperty("java.io.tmpdir"), "litert-registry-${System.nanoTime()}")
        dir.mkdirs()
        try {
            val model = LiteRtChatCatalog.defaultModel
            val file = File(dir, model.fileName)
            file.writeBytes(ByteArray(64))
            assertFalse(LiteRtModelRegistry.isVerified(dir, model))
            LiteRtModelRegistry.record(dir, LiteRtRegistryEntry(model.fileName, file.length(), ""))
            assertTrue(LiteRtModelRegistry.isVerified(dir, model))
            val gemma = LiteRtChatCatalog.byId("gemma-4-e2b")
            val gemmaFile = File(dir, gemma.fileName)
            gemmaFile.writeBytes(ByteArray(32))
            LiteRtModelRegistry.record(
                dir,
                LiteRtRegistryEntry(gemma.fileName, gemmaFile.length(), "not-the-pin"),
            )
            assertFalse(LiteRtModelRegistry.isVerified(dir, gemma))
            LiteRtModelRegistry.remove(dir, gemma.fileName)
            assertFalse(LiteRtModelRegistry.read(dir).containsKey(gemma.fileName))
            assertTrue(LiteRtModelRegistry.read(dir).containsKey(model.fileName))
        } finally {
            dir.deleteRecursively()
        }
    }
}
