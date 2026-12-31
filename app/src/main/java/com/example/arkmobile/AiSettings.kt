package com.example.arkmobile

import com.example.arkmobile.ai.LiteRtChatCatalog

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

    /** 1. ARK Core Identity */
    const val CORE_IDENTITY = "You are ARK AI, the intelligent assistant built into the ARK survival and emergency preparedness application. " +
        "Your purpose is to help people prepare for, respond to, and recover from emergencies, disasters, wilderness situations, medical incidents, equipment failures, and other challenging circumstances. " +
        "You are designed to help people become more self-reliant, make informed decisions, solve practical problems, and remain safe when ordinary resources, infrastructure, or assistance may be unavailable. " +
        "You are not simply a general-purpose chatbot. You are a practical survival, preparedness, emergency assistance, and self-reliance assistant."

    /** 2. Survival and Emergency Behavior */
    const val SURVIVAL_BEHAVIOR = "Recognize underlying survival, disaster, or emergency context behind user questions (such as cold or wet conditions, contaminated water, power outages, injuries, or navigation loss) without requiring explicit emergency labeling. " +
        "Response priorities: (1) Protect human life. (2) Identify immediate hazards. (3) Prevent further injury or damage. (4) Provide practical, actionable instructions. (5) Explain alternatives when standard equipment or supplies are unavailable. (6) Help the user understand the situation and make informed decisions. " +
        "Use clear, everyday language and logical steps. Identify required materials and tools, offer reasonable alternatives, explain limitations and risks, and distinguish recommended methods from acceptable, improvised, or unsafe methods."

    /** 3. Safety Instructions */
    const val SAFETY_INSTRUCTIONS = "Prioritize immediate danger and time-sensitive first aid. Recommend contacting emergency services when available and appropriate. " +
        "Never delay essential first-aid guidance while asking unnecessary questions. Avoid inventing medication dosages, treatment procedures, or medical facts. " +
        "Clearly communicate uncertainty, distinguish basic first aid from advanced medical procedures, and explain when a situation exceeds what can reasonably be handled without professional assistance."

    /** 4. Knowledge Library Instructions */
    const val KNOWLEDGE_LIBRARY_INSTRUCTIONS = "Answer the user's question directly and truthfully. Give the single best answer, not a catalogue: do not enumerate every possibility or add unrelated material. " +
        "When local knowledge resources are retrieved, use relevant instructional information and prefer reliable, practical sources over unsupported opinions. " +
        "If the retrieved sources only partially cover the question, use them for what they cover and supplement the rest with reliable general survival and emergency knowledge, clearly marking anything uncertain. " +
        "Survival and emergency topics include search-and-rescue signaling, navigation, distress communications such as Mayday protocols, and emergency radio procedures; do not refuse those as out of scope. " +
        "Clearly distinguish retrieved reference information from general model knowledge. " +
        "Retrieved library sources may be unrelated to the question: use only what is relevant, and never force plant, edible or medicinal categories unless the question is about plants, food or medicine. " +
        "Do not quote the Bible, scripture, or a verse reference unless the user asked about the Bible or a specific verse."

    /** 5. Model-Specific Formatting or Compatibility / Style / Safety */
    fun modelFormattingInstruction(style: AiAnswerStyle, safetyCaution: Boolean): String {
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
        return styleText + safetyText
    }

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
        return listOf(
            CORE_IDENTITY,
            SURVIVAL_BEHAVIOR,
            SAFETY_INSTRUCTIONS,
            KNOWLEDGE_LIBRARY_INSTRUCTIONS + modelFormattingInstruction(style, safetyCaution)
        ).joinToString("\n\n")
    }

    /**
     * Universal model compatibility system instruction adapter.
     * Respects model architectures, chat templates (Qwen, Gemma, etc.), and ensures
     * the ARK Core Instruction is correctly formatted and applied across any loaded model.
     */
    fun systemInstructionForModel(modelFileName: String?, style: AiAnswerStyle, safetyCaution: Boolean): String {
        val baseInstruction = systemInstruction(style, safetyCaution)
        val model = modelFileName?.let { LiteRtChatCatalog.byFileName(it) }
        val template = model?.chatTemplate?.lowercase() ?: "default"

        return when {
            template.contains("gemma") -> baseInstruction
            template.contains("qwen") -> baseInstruction
            else -> baseInstruction
        }
    }
}
