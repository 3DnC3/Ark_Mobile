package com.example.arkmobile.shared

import com.example.arkmobile.shared.model.DOWNLOAD_HEADROOM_BYTES
import com.example.arkmobile.shared.model.ModelCatalog
import com.example.arkmobile.shared.model.ModelFamily
import com.example.arkmobile.shared.model.WeightFiles
import com.example.arkmobile.shared.model.WeightStage
import com.example.arkmobile.shared.model.downloadAllowed
import com.example.arkmobile.shared.model.formatChatPrompt
import com.example.arkmobile.shared.model.nextSmallerQwen
import com.example.arkmobile.shared.model.rangeStart
import com.example.arkmobile.shared.model.recommendModel
import com.example.arkmobile.shared.model.sha256Matches
import com.example.arkmobile.shared.model.weightStage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelCatalogTest {
    private val gb = 1024L * 1024L * 1024L

    @Test
    fun pinsMatchTheHuggingFaceCheck() {
        val pins = mapOf(
            "qwen3.5-0.8b" to (532_517_120L to "bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517"),
            "qwen3.5-2b" to (1_280_835_840L to "aaf42c8b7c3cab2bf3d69c355048d4a0ee9973d48f16c731c0520ee914699223"),
            "qwen3.5-4b" to (2_740_937_888L to "00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4"),
            "gemma4-e2b" to (3_106_738_272L to "740185b21d22ceb83a11c3aa62ad5842ef32c70f6096d756bbee85a1e4ec34b8"),
        )
        assertEquals(pins.keys, ModelCatalog.entries.map { it.id }.toSet())
        ModelCatalog.entries.forEach { model ->
            val (bytes, hash) = pins.getValue(model.id)
            assertEquals(bytes, model.bytes)
            assertEquals(hash, model.sha256)
            assertTrue(model.url.contains(model.fileName))
        }
    }

    @Test
    fun recommendationFollowsRamAndSkipsGemma() {
        assertEquals("qwen3.5-2b", recommendModel(null)?.id)
        assertEquals("qwen3.5-2b", recommendModel(0L)?.id)
        assertEquals("qwen3.5-0.8b", recommendModel(3L * gb)?.id)
        assertEquals("qwen3.5-2b", recommendModel(4L * gb)?.id)
        assertEquals("qwen3.5-2b", recommendModel(6L * gb)?.id)
        assertEquals("qwen3.5-4b", recommendModel(7L * gb)?.id)
        assertEquals("qwen3.5-4b", recommendModel(16L * gb)?.id)
        assertEquals(ModelFamily.Qwen, recommendModel(16L * gb)?.family)
    }

    @Test
    fun nextSmallerStepsDownTheQwenLine() {
        assertEquals("qwen3.5-2b", nextSmallerQwen("qwen3.5-4b")?.id)
        assertEquals("qwen3.5-0.8b", nextSmallerQwen("qwen3.5-2b")?.id)
        assertNull(nextSmallerQwen("qwen3.5-0.8b"))
        assertNull(nextSmallerQwen("gemma4-e2b"))
    }

    @Test
    fun downloadRulesUseHeadroomRangeAndHash() {
        val model = ModelCatalog.byId("qwen3.5-0.8b")!!
        assertFalse(downloadAllowed(model.bytes, model))
        assertTrue(downloadAllowed(model.bytes + DOWNLOAD_HEADROOM_BYTES, model))
        assertEquals(0L, rangeStart(-1L))
        assertEquals(40L, rangeStart(40L))
        assertTrue(sha256Matches(model.sha256.uppercase(), model.sha256))
        assertFalse(sha256Matches("abc", model.sha256))
        assertEquals(WeightStage.Ready, weightStage(WeightFiles(10L, 4L)))
        assertEquals(WeightStage.Partial, weightStage(WeightFiles(0L, 4L)))
        assertEquals(WeightStage.Absent, weightStage(WeightFiles(0L, 0L)))
    }

    @Test
    fun promptKeepsTheUserLineAndTheAssistantCue() {
        val qwen = formatChatPrompt(ModelFamily.Qwen, "  purify water  ")
        assertTrue(qwen.contains("purify water"))
        assertTrue(qwen.contains("<|im_start|>assistant"))
        assertTrue(qwen.contains("</think>"))
        val gemma = formatChatPrompt(ModelFamily.Gemma, "shelter")
        assertTrue(gemma.startsWith("<bos><|turn>user\n"))
        assertTrue(gemma.contains("<|turn>model\n"))
    }
}
