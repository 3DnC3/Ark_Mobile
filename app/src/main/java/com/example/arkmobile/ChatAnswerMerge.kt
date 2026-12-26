package com.example.arkmobile

/**
 * Keeps the answer already visible in the chat bubble and extracts only the
 * new part of a later library pass. Small local models often replay the draft
 * before adding facts; that repeated text must not be shown a second time.
 */
object ChatAnswerMerge {

    private val leadingLabels = listOf(
        "additional information:",
        "additional info:",
        "more information:",
        "more info:",
        "new information:",
        "update:",
        "updated answer:",
        "addition:",
        "continuation:",
    )

    /**
     * Returns the part of [revised] that is not already in [original].
     * While a streamed revision is still replaying [original], returns "".
     */
    fun additionalOnly(original: String, revised: String): String {
        val base = original.trim()
        val source = stripLeadingLabels(revised.trimStart())
        if (source.isBlank()) return ""
        if (base.isEmpty()) return source.trim()

        val baseNorm = normalize(base)
        val sourceNorm = normalize(source)
        if (baseNorm.isEmpty() || sourceNorm.isEmpty()) return ""

        // Still streaming the repeated draft: nothing new yet.
        if (baseNorm.startsWith(sourceNorm)) return ""

        if (sourceNorm.startsWith(baseNorm)) {
            val cut = rawIndexAfterNormalized(source, baseNorm.length)
            return cleanRemainder(source.substring(cut))
        }
        // A repeated copy of the whole draft anywhere else must not reappear.
        val repeatAt = sourceNorm.indexOf(baseNorm)
        if (repeatAt >= 0) {
            val rawStart = rawIndexOfNormalized(source, repeatAt)
            val afterRepeat = repeatAt + baseNorm.length
            val rawEnd = if (afterRepeat < sourceNorm.length) {
                rawIndexOfNormalized(source, afterRepeat)
            } else {
                source.length
            }
            return cleanRemainder(source.substring(0, rawStart) + source.substring(rawEnd))
        }

        // The model copied most of the draft, then continued with new facts.
        val common = commonPrefixLength(baseNorm, sourceNorm)
        val needed = minOf(baseNorm.length, maxOf(12, baseNorm.length / 2))
        if (common >= needed && common >= 8) {
            val cut = rawIndexAfterNormalized(source, common)
            return cleanRemainder(source.substring(cut))
        }

        return cleanRemainder(source)
    }

    private fun cleanRemainder(raw: String): String {
        val trimmed = raw.trimStart { char ->
            char.isWhitespace() || char in ",.;:!?\u2013\u2014"
        }
        return stripLeadingLabels(trimmed).trim()
    }

    private fun stripLeadingLabels(text: String): String {
        var current = text.trimStart { char ->
            char.isWhitespace() || char == '#' || char == '*' || char == '>' || char == '-'
        }
        for (label in leadingLabels) {
            if (current.startsWith(label, ignoreCase = true)) {
                current = current.substring(label.length).trimStart { char ->
                    char.isWhitespace() || char == ':' || char == '-' || char == '*'
                }
                break
            }
        }
        return current
    }

    // Compares only letters and digits, so spacing, markdown and punctuation
    // differences do not let the draft slip through as "new" text.
    private fun normalize(text: String): String = buildString {
        for (char in text) {
            if (char.isLetterOrDigit()) append(char.lowercaseChar())
        }
    }

    private fun rawIndexAfterNormalized(text: String, count: Int): Int {
        var seen = 0
        for (index in text.indices) {
            if (!text[index].isLetterOrDigit()) continue
            seen++
            if (seen == count) return index + 1
        }
        return text.length
    }

    private fun rawIndexOfNormalized(text: String, normalizedIndex: Int): Int {
        var seen = 0
        for (index in text.indices) {
            if (!text[index].isLetterOrDigit()) continue
            if (seen == normalizedIndex) return index
            seen++
        }
        return text.length
    }

    private fun commonPrefixLength(first: String, second: String): Int {
        val limit = minOf(first.length, second.length)
        var index = 0
        while (index < limit && first[index] == second[index]) index++
        return index
    }
}
