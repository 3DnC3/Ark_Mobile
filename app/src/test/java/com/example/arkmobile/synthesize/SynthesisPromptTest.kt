package com.example.arkmobile.synthesize

import com.example.arkmobile.pack.PackPassage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SynthesisPromptTest {
    @Test
    fun promptTurnsThinkingOffAndKeepsThePassage() {
        val prompt = SynthesisPrompt.build("sample valve", listOf(passage("The sample valve note is a placeholder drill.")))
        assertTrue(prompt.contains("<think>\n\n</think>"))
        assertTrue(prompt.contains("The sample valve note is a placeholder drill."))
        assertTrue(prompt.contains(SynthesisPrompt.NOT_FOUND))
        assertTrue(prompt.contains("[1] placeholder.txt"))
    }

    @Test
    fun parseSplitsUnverifiedAndDropsThinkText() {
        val raw = "<think>hidden</think>\nThe valve is in passage [1].\nUNVERIFIED:\nA general remark."
        val (answer, unverified) = SynthesisPrompt.parse(raw)
        assertEquals("The valve is in passage [1].", answer)
        assertEquals("A general remark.", unverified)
        assertTrue(!answer.contains("hidden"))
    }

    @Test
    fun aShortFileFailsTheChecksumRule() {
        val message = AnswerModelPolicy.refusal(
            length = 12,
            publishedMatch = false,
            gguf = false,
            allowLarge = false,
            totalRam = 8L * 1024 * 1024 * 1024,
        )
        assertTrue(message!!.contains("checksum"))
    }

    @Test
    fun aLargerFileStaysOffUntilTheSwitchAndMemoryAllowIt() {
        val blocked = AnswerModelPolicy.refusal(
            length = AnswerModelPolicy.BYTES + 1,
            publishedMatch = false,
            gguf = true,
            allowLarge = false,
            totalRam = AnswerModelPolicy.LARGE_RAM_BYTES,
        )
        assertTrue(blocked!!.contains("stays off"))
        val allowed = AnswerModelPolicy.refusal(
            length = AnswerModelPolicy.BYTES + 1,
            publishedMatch = false,
            gguf = true,
            allowLarge = true,
            totalRam = AnswerModelPolicy.LARGE_RAM_BYTES,
        )
        assertNull(allowed)
        assertNull(AnswerModelPolicy.copyCap(AnswerModelPolicy.BYTES + 10, allowLarge = false))
    }

    @Test
    fun thePublishedFileIsRefusedOnASmallPhone() {
        val message = AnswerModelPolicy.refusal(
            length = AnswerModelPolicy.BYTES,
            publishedMatch = true,
            gguf = true,
            allowLarge = false,
            totalRam = 4L * 1024 * 1024 * 1024,
        )
        assertTrue(message!!.contains("enough memory"))
    }

    private fun passage(body: String) = PackPassage(
        chunkId = 1,
        sourceName = "placeholder.txt",
        source = "placeholder.txt",
        pageNumber = null,
        sectionTitle = "",
        body = body,
        score = 1.0,
    )
}
