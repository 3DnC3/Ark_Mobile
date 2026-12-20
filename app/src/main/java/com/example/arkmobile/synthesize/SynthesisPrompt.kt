package com.example.arkmobile.synthesize

import com.example.arkmobile.pack.PackPassage

internal data class Synthesis(
    val answer: String,
    val unverified: String,
    val note: String,
)

/**
 * Builds the non-thinking Qwen3 prompt and splits the model text. An empty
 * think block is the published way to turn thinking off.
 */
internal object SynthesisPrompt {
    const val NOT_FOUND = "Not found in your offline manuals."
    private val THINK = Regex("(?s)<think>.*?</think>")
    private val UNVERIFIED = Regex("(?m)^UNVERIFIED:\\s*")

    fun build(query: String, passages: List<PackPassage>): String {
        val header = "<|im_start|>system\n" +
            "You answer only from the numbered passages. Cite a passage number in square brackets " +
            "when you use it. If the passages do not contain the answer, reply with exactly this " +
            "sentence: $NOT_FOUND Any remark that is not stated in the passages goes under a line " +
            "that says UNVERIFIED:. Do not invent a procedure.\n" +
            "<|im_end|>\n" +
            "<|im_start|>user\n" +
            "Question: ${query.trim()}\n\nPassages:\n"
        val tail = "<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n"
        val budget = (AnswerModelPolicy.CONTEXT - AnswerModelPolicy.MAX_TOKENS) * 3
        val body = StringBuilder()
        var used = header.length + tail.length
        for ((index, passage) in passages.withIndex()) {
            val block = format(index + 1, passage)
            val room = budget - used
            if (room <= 0) break
            if (body.isNotEmpty() && block.length > room) break
            val piece = if (block.length > room) block.take(room) else block
            body.append(piece)
            used += piece.length
        }
        return header + body + tail
    }

    fun parse(raw: String): Pair<String, String> {
        val cleaned = THINK.replace(raw, "").trim().removePrefix("ANSWER:").trim()
        val marker = UNVERIFIED.find(cleaned) ?: return cleaned to ""
        val answer = cleaned.substring(0, marker.range.first).trim()
        val unverified = cleaned.substring(marker.range.last + 1).trim()
        return answer to unverified
    }

    private fun format(number: Int, passage: PackPassage): String {
        val page = passage.pageNumber?.let { " page $it" }.orEmpty()
        return "[$number] ${passage.sourceName}$page\n${passage.body}\n"
    }
}
