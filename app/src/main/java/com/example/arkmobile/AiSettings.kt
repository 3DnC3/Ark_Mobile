package com.example.arkmobile

/** How a chat question uses the on-device library index. */
enum class AiLibrarySearchMode {
    /** Answer from the model first, then search the library and append new facts. */
    MODEL_AND_LIBRARY,

    /** Answer only from the model's own knowledge. */
    MODEL_ONLY,

    /** Search the library first and include matching passages while answering. */
    LIBRARY_FIRST,
}

/** Answer length and speed preset. Values are output-token budgets. */
enum class AiAnswerLength(val outputTokens: Int, val thinkingTokens: Int) {
    CONCISE(384, 64),
    BALANCED(1024, 256),
    DETAILED(1536, 384),
}

/** Answer tone preset. */
enum class AiAnswerStyle {
    STRICT,
    CREATIVE,
}

/** Pure policy helpers shared by chat, the model manager, and unit tests. */
object AiSettingsPolicy {

    private const val PROMPT_RESERVE_TOKENS = 256

    /**
     * Concrete output-token cap for one model conversation. It stays inside
     * the model's context budget so a long preset cannot crowd out the prompt.
     */
    fun outputTokenLimit(length: AiAnswerLength, contextTokens: Int): Int {
        val room = (contextTokens - PROMPT_RESERVE_TOKENS).coerceAtLeast(128)
        return minOf(length.outputTokens, room)
    }

    /** System instruction for a chat conversation under the selected settings. */
    fun systemInstruction(style: AiAnswerStyle, safetyCaution: Boolean): String {
        val base = "Answer the user's question directly and truthfully. Give the single best answer, " +
            "not a catalogue: do not enumerate every possibility or add unrelated material. " +
            "Retrieved library sources may be unrelated to the question: use only what is " +
            "relevant, and never force plant, edible or medicinal categories unless the " +
            "question is about plants, food or medicine. " +
            "Do not quote the Bible, scripture, or a verse reference unless the user asked about the Bible or a specific verse."
        val styleText = when (style) {
            AiAnswerStyle.STRICT ->
                " Stay strictly factual and practical. Do not invent facts, statistics, or sources."
            AiAnswerStyle.CREATIVE ->
                " You may suggest practical alternatives and creative ideas, but label uncertain " +
                    "or speculative suggestions as ideas rather than facts."
        }
        val safetyText = if (safetyCaution) {
            " For medical, first-aid, or safety-critical questions, include a brief caution that the " +
                "answer is general information, not professional care, and encourage getting " +
                "qualified help or emergency services when the situation is serious."
        } else {
            ""
        }
        return base + styleText + safetyText
    }
}
