package com.example.arkmobile.ai

/**
 * Shared Qwen2-VL companion. One download serves every primary chat model.
 * The chat model never stays in memory beside it.
 */
object VisionCompanion {

    const val UNCERTAINTY = "Possible identifications are not confirmed facts."

    fun model(): LiteRtChatCatalog.Model = LiteRtChatCatalog.visionModel()

    /** Camera and gallery stay hidden until the file is installed and the user has enabled it. */
    fun controlsVisible(installed: Boolean, enabled: Boolean): Boolean = installed && enabled

    /**
     * The consent dialog runs once, when the first primary model finishes downloading.
     * Later primary downloads must not ask again or fetch another copy.
     */
    fun shouldOffer(
        finishedIsPrimary: Boolean,
        verifiedPrimaryCountBefore: Int,
        offerAnswered: Boolean,
    ): Boolean = finishedIsPrimary && verifiedPrimaryCountBefore == 0 && !offerAnswered

    fun analysisRequest(question: String): String = """
        Look at the photograph and write a report the chat model will read.

        Question: $question

        Include these sections:
        Identified objects
        Visible characteristics
        Possible identifications
        Confidence or uncertainty
        Relevant observations

        $UNCERTAINTY Say when you are unsure. Describe only what is visible.
    """.trim()

    fun analysisContext(originalQuestion: String, analysis: String): String = """
        Photograph analysis from the vision model for the question "${originalQuestion.trim()}":
        ${analysis.trim()}

        $UNCERTAINTY Use the analysis when it bears on the user's question. Do not state an uncertain identification as a fact, and do not add visual details that are not in the analysis.
    """.trim()

    fun appendToPrompt(prompt: String, analysisContext: String?): String {
        if (analysisContext.isNullOrBlank()) return prompt
        return prompt + "\n\n" + analysisContext
    }
}
