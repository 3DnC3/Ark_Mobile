package com.example.arkmobile.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatModelCatalogTest {

    @Test
    fun pinsMatchTheNomadPocketSelection() {
        assertEquals(
            listOf("qwen3.5-0.8b", "qwen3.5-2b", "qwen3.5-4b", "gemma4-e2b"),
            ChatModelCatalog.models.map { it.id },
        )
        ChatModelCatalog.models.forEach { model ->
            assertTrue(model.fileName.endsWith(".gguf"))
            assertEquals(64, model.sha256.length)
            assertTrue(model.url.contains("/resolve/"))
        }
    }

    @Test
    fun unknownRamRecommendsTheTwoBillionQwen() {
        assertEquals("qwen3.5-2b", ChatModelCatalog.recommend(null).id)
        assertEquals("qwen3.5-2b", ChatModelCatalog.recommend(0L).id)
    }

    @Test
    fun recommendationFollowsComfortableRam() {
        val gib = 1024L * 1024L * 1024L
        assertEquals("qwen3.5-0.8b", ChatModelCatalog.recommend(7L * gib / 2).id)
        assertEquals("qwen3.5-2b", ChatModelCatalog.recommend(6L * gib).id)
        assertEquals("qwen3.5-4b", ChatModelCatalog.recommend(8L * gib).id)
    }

    @Test
    fun qwenPromptClosesTheThinkBlock() {
        val model = ChatModelCatalog.byFileName("Qwen3.5-0.8B-Q4_K_M.gguf")!!
        val prompt = ChatModelCatalog.wrapPrompt(model, "purify water")
        assertTrue(prompt.contains("<|im_start|>user\npurify water<|im_end|>"))
        assertTrue(prompt.contains("<think>\n\n</think>"))
    }
}
