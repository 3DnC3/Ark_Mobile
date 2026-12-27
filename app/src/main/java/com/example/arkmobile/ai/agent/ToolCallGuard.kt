package com.example.arkmobile.ai.agent

/**
 * Decides whether a model tool call may become a map card.
 *
 * The router runs first. This guard is only for a library question the router
 * did not take. A map call is kept when the question itself asks where the
 * user is, or where a saved pin is, and the model's place is that same place.
 * Any other call is ignored and the library path answers.
 */
object ToolCallGuard {

    fun mightAskForAPlace(message: String, savedPinTitles: List<String>): Boolean {
        val text = normalize(message)
        if (text.isEmpty() || isTravel(text)) return false
        if (isHere(text)) return true
        return askedTitle(text, savedPinTitles) != null
    }

    fun decisionPrompt(question: String, savedPinTitles: List<String>): String {
        val names = savedPinTitles
            .take(MAX_TITLES)
            .joinToString(", ") { title -> title.replace("\"", "'") }
            .ifBlank { "none" }
        return "Reply with one JSON object and no other text. " +
            "Use {\"tool\":\"search_map\",\"query\":\"<place>\"} only when the user asks where they are or where a saved place is. " +
            "Otherwise use {\"tool\":\"none\"}. " +
            "Saved places: $names. " +
            "User: $question"
    }

    fun parse(raw: String): ToolCall? {
        val match = TOOL.find(raw) ?: return null
        val name = match.groupValues[1]
        if (name == "none") return ToolCall(ToolName.NONE, "")
        if (name != "search_map") return null
        val query = QUERY.find(match.value)?.groupValues?.get(1).orEmpty()
        return ToolCall(ToolName.SEARCH_MAP, query)
    }

    /**
     * Null means ignore the call. A map decision is safe to show with [MapCards].
     */
    fun acceptedMap(
        message: String,
        call: ToolCall,
        savedPinTitles: List<String>,
    ): AgentDecision? {
        if (call.name != ToolName.SEARCH_MAP) return null
        val text = normalize(message)
        if (text.isEmpty() || isTravel(text)) return null
        if (isHere(text)) {
            val named = queryTitle(call.query, savedPinTitles)
            if (named != null) return null
            return AgentDecision(AgentKind.MAP, mapAction = MapAction.WHERE_AM_I)
        }
        val asked = askedTitle(text, savedPinTitles) ?: return null
        val named = queryTitle(call.query, savedPinTitles) ?: return null
        if (normalize(asked) != normalize(named)) return null
        val routed = AgentRouter.decide(
            "take me to $asked",
            AgentContext(savedPinTitles = savedPinTitles),
        )
        return routed.takeIf { it.kind == AgentKind.MAP }
    }

    private fun askedTitle(text: String, savedPinTitles: List<String>): String? {
        val remainder = whereRemainder(text) ?: return null
        return titleAtEnd(remainder, savedPinTitles)
    }

    private fun queryTitle(query: String, savedPinTitles: List<String>): String? {
        return titleAtEnd(normalize(query), savedPinTitles)
    }

    private fun titleAtEnd(haystack: String, savedPinTitles: List<String>): String? {
        var best: String? = null
        var bestLength = -1
        for (title in savedPinTitles) {
            val words = normalize(title)
            if (words.length < 3) continue
            if (haystack == words || haystack.endsWith(" " + words)) {
                if (words.length > bestLength) {
                    best = title
                    bestLength = words.length
                }
            }
        }
        return best
    }

    private fun whereRemainder(text: String): String? {
        for (lead in WHERE_LEADS) {
            val marker = "$lead "
            val at = text.indexOf(marker)
            if (at < 0) continue
            return stripArticle(text.substring(at + marker.length).trim())
        }
        return null
    }

    private fun stripArticle(text: String): String {
        var rest = text
        while (true) {
            val article = ARTICLES.firstOrNull { rest.startsWith("$it ") } ?: return rest
            rest = rest.removePrefix("$article ").trim()
        }
    }

    private fun isHere(text: String): Boolean {
        return "where am i" in text ||
            "my coordinates" in text ||
            "my location" in text ||
            "my position" in text
    }

    private fun isTravel(text: String): Boolean {
        if (TRAVEL.any { it in text }) return true
        return " from " in text && " to " in text
    }

    private fun normalize(raw: String): String {
        var text = raw.lowercase().trim()
        for ((from, to) in CONTRACTIONS) {
            text = text.replace(from, to)
        }
        text = text.replace(Regex("[^a-z0-9# ]"), " ")
        text = text.replace(Regex("\\s+"), " ").trim()
        return text
    }

    private const val MAX_TITLES = 30

    private val CONTRACTIONS = listOf(
        "where's" to "where is",
        "what's" to "what is",
        "whats" to "what is",
        "i'm" to "i am",
    )

    private val ARTICLES = listOf("the", "a", "an", "my")

    private val WHERE_LEADS = listOf(
        "where did i leave",
        "where did i put",
        "where did i save",
        "where can i find",
        "where is",
        "where are",
        "where was",
    )

    private val TRAVEL = listOf(
        "how long",
        "how far",
        "travel time",
        "drive time",
        "driving time",
        "route from",
        "directions from",
        "meeting point",
        "weather alert",
        "alerts near",
    )

    private val TOOL = Regex("""\{[^{}]*"tool"\s*:\s*"(search_map|none)"[^{}]*\}""")
    private val QUERY = Regex(""""query"\s*:\s*"([^"]*)"""")
}

enum class ToolName {
    SEARCH_MAP,
    NONE,
}

data class ToolCall(
    val name: ToolName,
    val query: String = "",
)