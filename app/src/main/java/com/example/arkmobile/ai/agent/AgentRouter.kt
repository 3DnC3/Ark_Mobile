package com.example.arkmobile.ai.agent

/**
 * Chooses which assistant path handles one user message.
 *
 * Map is only for questions this phone can answer from a location fix or from
 * saved pin titles the caller supplies. Place categories, routes, and travel
 * time stay on the library path.
 */
object AgentRouter {

    fun decide(message: String, context: AgentContext = AgentContext()): AgentDecision {
        val text = normalize(message)
        if (text.isEmpty()) return AgentDecision(AgentKind.LIBRARY)
        emergencyDecision(text)?.let { return it }
        mapDecision(text, context)?.let { return it }
        if (text in CHAT) return AgentDecision(AgentKind.CHAT)
        return AgentDecision(AgentKind.LIBRARY)
    }

    private fun emergencyDecision(text: String): AgentDecision? {
        val topic = EMERGENCY_KEYWORDS.firstOrNull { keyword -> keyword in text } ?: return null
        return AgentDecision(AgentKind.EMERGENCY, pinQuery = topic)
    }

    private fun mapDecision(text: String, context: AgentContext): AgentDecision? {
        if (isTravelOrAlert(text)) return null
        if (text in WHERE_AM_I) {
            return AgentDecision(AgentKind.MAP, mapAction = MapAction.WHERE_AM_I)
        }
        choiceDecision(text, context)?.let { return it }
        previousDecision(text, context)?.let { return it }
        return savedPinDecision(text, context)
    }

    private fun choiceDecision(text: String, context: AgentContext): AgentDecision? {
        if (context.previousMapChoices.isEmpty()) return null
        val index = choiceIndex(text) ?: return null
        if (index !in context.previousMapChoices.indices) return null
        return AgentDecision(
            kind = AgentKind.MAP,
            mapAction = MapAction.CHOICE,
            pinQuery = context.previousMapChoices[index],
            pinMatches = listOf(context.previousMapChoices[index]),
            choiceIndex = index,
        )
    }

    private fun previousDecision(text: String, context: AgentContext): AgentDecision? {
        if (context.previousMapChoices.isEmpty()) return null
        if (text !in PREVIOUS) return null
        val last = context.previousMapChoices.last()
        return AgentDecision(
            kind = AgentKind.MAP,
            mapAction = MapAction.PREVIOUS,
            pinQuery = last,
            pinMatches = listOf(last),
        )
    }

    private fun savedPinDecision(text: String, context: AgentContext): AgentDecision? {
        val query = pinQuery(text) ?: return null
        val matches = if (query == PARKED) {
            context.savedPinTitles.filter { title ->
                val words = normalize(title).split(" ")
                PARKED_TITLE.any { word -> word in words }
            }
        } else {
            context.savedPinTitles.filter { pinMatches(query, it) }
        }
        if (matches.isEmpty() && (query in BLOCKED_PLACE || query == PARKED)) {
            return if (query == PARKED) {
                AgentDecision(AgentKind.MAP, mapAction = MapAction.SAVED_PIN, pinQuery = query)
            } else {
                null
            }
        }
        return AgentDecision(
            kind = AgentKind.MAP,
            mapAction = MapAction.SAVED_PIN,
            pinQuery = query,
            pinMatches = matches,
        )
    }

    private fun pinQuery(text: String): String? {
        if (text in PARKED_PHRASES) return PARKED
        for (lead in PIN_LEADS) {
            if (!text.startsWith("$lead ")) continue
            val rest = stripArticle(text.removePrefix("$lead ").trim())
            return rest.ifEmpty { null }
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

    private fun pinMatches(query: String, title: String): Boolean {
        val q = query.split(" ").filter { it.isNotEmpty() }
        val t = normalize(title).split(" ").filter { it.isNotEmpty() }
        if (q.isEmpty() || t.isEmpty()) return false
        if (q == t) return true
        if (q.size >= t.size) return false
        if (q.joinToString(" ").length < 3) return false
        return containsSequence(t, q)
    }

    private fun containsSequence(words: List<String>, query: List<String>): Boolean {
        if (query.size > words.size) return false
        for (start in 0..words.size - query.size) {
            if (words.subList(start, start + query.size) == query) return true
        }
        return false
    }

    private fun choiceIndex(text: String): Int? {
        WORDS.entries.firstOrNull { (phrase, _) -> text == phrase || text == "the $phrase" }
            ?.let { return it.value }
        val number = NUMBER.matchEntire(text)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return number - 1
    }

    private fun isTravelOrAlert(text: String): Boolean {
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
        for (lead in POLITE) {
            if (text.startsWith("$lead ")) text = text.removePrefix("$lead ").trim()
        }
        return text
    }

    private const val PARKED = "parked"

    private val CONTRACTIONS = listOf(
        "where's" to "where is",
        "what's" to "what is",
        "whats" to "what is",
        "i'm" to "i am",
        "that's" to "that is",
    )

    private val POLITE = listOf("please", "could you", "can you", "would you")

    private val ARTICLES = listOf("the", "a", "an", "my")

    private val WHERE_AM_I = setOf(
        "where am i",
        "where am i now",
        "where am i right now",
        "what is my location",
        "what is my position",
        "my location",
        "my coordinates",
        "show me where i am",
        "show my location",
    )

    private val CHAT = setOf(
        "hi",
        "hello",
        "hey",
        "hello there",
        "hey there",
        "greetings",
        "howdy",
        "good morning",
        "good afternoon",
        "good evening",
        "how are you",
        "how are you doing",
        "thanks",
        "thank you",
        "thanks a lot",
        "thank you very much",
        "bye",
        "goodbye",
        "see you",
        "who are you",
        "what can you do",
        "tell me a joke",
        "tell a joke",
        "make that shorter",
        "make it shorter",
        "make this shorter",
        "translate that",
        "translate this",
    )

    private val PIN_LEADS = listOf(
        "take me to",
        "navigate to",
        "bring me to",
        "where did i save",
        "where did i put",
        "where is my",
    )

    private val PARKED_PHRASES = setOf(
        "where did i park",
        "where did i park the car",
        "where is the car",
    )

    private val PARKED_TITLE = listOf("car", "truck", "parking", "parked")

    private val BLOCKED_PLACE = setOf(
        "pharmacy",
        "pharmacies",
        "hospital",
        "hospitals",
        "clinic",
        "clinics",
        "fuel",
        "gas",
        "gas station",
        "water",
        "shelter",
        "police",
        "fire station",
        "aed",
        "defibrillator",
    )

    private val PREVIOUS = setOf(
        "how do i get there",
        "take me there",
        "go there",
        "directions there",
        "navigate there",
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

    private val EMERGENCY_KEYWORDS = listOf(
        "how to do cpr",
        "cpr steps",
        "perform cpr",
        "cpr instructions",
        "choking first aid",
        "heimlich maneuver",
        "someone is choking",
        "how to stop bleeding",
        "tourniquet",
        "treat a burn",
        "burn first aid",
    )

    private val WORDS = mapOf(
        "first one" to 0,
        "second one" to 1,
        "third one" to 2,
        "fourth one" to 3,
        "fifth one" to 4,
    )

    private val NUMBER = Regex("""(?:option|number|choice|#)\s*([1-5])""")
}

enum class AgentKind {
    CHAT,
    MAP,
    LIBRARY,
    EMERGENCY,
}

enum class MapAction {
    WHERE_AM_I,
    SAVED_PIN,
    CHOICE,
    PREVIOUS,
}

data class AgentContext(
    val savedPinTitles: List<String> = emptyList(),
    val previousMapChoices: List<String> = emptyList(),
    /** Carried for the map card. Classification does not depend on it. */
    val hasLocationFix: Boolean = false,
)

data class AgentDecision(
    val kind: AgentKind,
    val mapAction: MapAction? = null,
    val pinQuery: String = "",
    val pinMatches: List<String> = emptyList(),
    val choiceIndex: Int? = null,
)
