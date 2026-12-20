package com.example.arkmobile.diagnose

/**
 * Timing lines for the phone procedure. A line is numbers and fixed labels.
 * Query text and document text are not accepted.
 */
internal object SurvivalDiagnostics {
    const val CRITICAL_RECALL_MIN = 1.0
    const val PREF_KEY = "key_survival_diagnostics"

    private val kinds = setOf(
        "cards", "search", "load", "generate", "trim", "unload", "resume", "recall",
    )
    private val keys = setOf(
        "openMs", "modelLoaded", "pssKb", "ms", "status", "passages", "cold",
        "tokens", "tokensPerSec", "level", "reason", "unclean", "session", "bucket", "count", "recall",
    )
    private val labels = setOf(
        "true", "false",
        "critical", "general",
        "inactivity", "trim", "low", "test",
        "MISSING", "REJECTED", "UNREADABLE", "HYBRID",
        "KEYWORD_ONLY_NO_EMBEDDER", "KEYWORD_ONLY_NO_VECTORS", "KEYWORD_ONLY_EMBED_FAILED",
        "KEYWORD_SCAN_NO_EMBEDDER", "KEYWORD_SCAN_NO_VECTORS", "KEYWORD_SCAN_EMBED_FAILED",
    )

    fun isEnabled(compiledIn: Boolean, preference: Boolean): Boolean = compiledIn && preference

    fun event(kind: String, fields: Map<String, String>): String? {
        if (kind !in kinds) return null
        val kept = LinkedHashMap<String, String>()
        for ((key, value) in fields) {
            if (key !in keys || !safe(value)) continue
            kept[key] = value
        }
        if (kept.isEmpty()) return null
        return buildString {
            append(kind)
            for ((key, value) in kept) {
                append(' ')
                append(key)
                append('=')
                append(value)
            }
        }
    }

    fun header(): String = """
        Ark Mobile survival diagnostics
        Thresholds below are an UNVALIDATED ESTIMATE. They are not device results.
        cards openMs maximum=500
        search ms maximum=2000
        load ms maximum=5000
        peak pssKb maximum=3500000
        tokensPerSec minimum=2.0
        general Recall@3 minimum=0.67
        critical Recall@3 minimum=1.0 do-not-lower
        unclean exits during the switch check maximum=0
    """.trimIndent()

    fun exportText(events: List<String>): String {
        val body = events.mapNotNull { line ->
            event(line.substringBefore(' '), fieldsOf(line))
        }
        val peak = body.mapNotNull { line ->
            fieldsOf(line)["pssKb"]?.toIntOrNull()
        }.maxOrNull()
        return buildString {
            append(header())
            append("\npeak pssKb=")
            append(peak?.toString() ?: "none")
            append("\n")
            if (body.isEmpty()) append("events=none\n")
            for (line in body) {
                append(line)
                append('\n')
            }
        }
    }

    private fun fieldsOf(line: String): Map<String, String> {
        val parts = line.split(' ')
        if (parts.size < 2) return emptyMap()
        val fields = LinkedHashMap<String, String>()
        for (part in parts.drop(1)) {
            val cut = part.indexOf('=')
            if (cut <= 0) continue
            fields[part.substring(0, cut)] = part.substring(cut + 1)
        }
        return fields
    }

    private fun safe(value: String): Boolean {
        if (value in labels) return true
        if (value.isEmpty() || value.length > 16) return false
        var dot = false
        for ((index, ch) in value.withIndex()) {
            if (ch == '-' && index == 0) continue
            if (ch == '.' && !dot) {
                dot = true
                continue
            }
            if (!ch.isDigit()) return false
        }
        return value.any { it.isDigit() }
    }
}
