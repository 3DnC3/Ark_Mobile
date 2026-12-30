package com.example.arkmobile.fieldtools.morse

/** International Morse. SOS as one group is the distress prosign, not three letters. */
object MorseCode {
    private val byChar: Map<Char, String> = mapOf(
        'A' to ".-", 'B' to "-...", 'C' to "-.-.", 'D' to "-..", 'E' to ".", 'F' to "..-.",
        'G' to "--.", 'H' to "....", 'I' to "..", 'J' to ".---", 'K' to "-.-", 'L' to ".-..",
        'M' to "--", 'N' to "-.", 'O' to "---", 'P' to ".--.", 'Q' to "--.-", 'R' to ".-.",
        'S' to "...", 'T' to "-", 'U' to "..-", 'V' to "...-", 'W' to ".--", 'X' to "-..-",
        'Y' to "-.--", 'Z' to "--..",
        '0' to "-----", '1' to ".----", '2' to "..---", '3' to "...--", '4' to "....-",
        '5' to ".....", '6' to "-....", '7' to "--...", '8' to "---..", '9' to "----.",
        '.' to ".-.-.-", ',' to "--..--", '?' to "..--..", '/' to "-..-.",
        '=' to "-...-", '+' to ".-.-",
    )

    private val byPattern: Map<String, String> =
        byChar.entries.associate { (char, pattern) -> pattern to char.toString() } +
            mapOf(DISTRESS to "SOS")

    const val DISTRESS = "...---..."

    val reference: List<Pair<String, String>> =
        ("ABCDEFGHIJKLMNOPQRSTUVWXYZ".map { it.toString() } +
            ("0123456789".map { it.toString() }) +
            listOf(".", ",", "?", "/", "SOS"))
            .map { label ->
                val pattern = if (label == "SOS") DISTRESS else byChar.getValue(label[0])
                label to pattern
            }

    fun lookup(pattern: String): String? = byPattern[pattern]

    data class Encoded(val morse: String, val skipped: String)

    fun encode(text: String): Encoded {
        val skipped = StringBuilder()
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.mapNotNull { word ->
            val letters = mutableListOf<String>()
            word.uppercase().forEach { ch ->
                val pattern = byChar[ch]
                if (pattern == null) skipped.append(ch) else letters.add(pattern)
            }
            letters.takeIf { it.isNotEmpty() }?.joinToString(" ")
        }
        return Encoded(words.joinToString(" / "), skipped.toString())
    }

    /** Decode a hand-entered string. Unknown groups stay in brackets. */
    fun decode(morse: String): String {
        val trimmed = morse.trim()
        if (trimmed.isEmpty()) return ""
        return trimmed.split("/").joinToString(" ") { word ->
            word.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString("") { pattern ->
                val cleaned = pattern.filter { it == '.' || it == '-' || it == '\u00b7' || it == '\u2212' || it == '\u2013' }
                    .replace('\u00b7', '.')
                    .replace('\u2212', '-')
                    .replace('\u2013', '-')
                lookup(cleaned) ?: "[$cleaned]"
            }
        }.trim()
    }
}

data class MorsePulse(val on: Boolean, val durationMs: Long)

fun morseUnitMs(wpm: Int): Long = 1200L / wpm.coerceIn(4, 40)

fun pulsesForText(text: String, wpm: Int): List<MorsePulse> {
    val encoded = MorseCode.encode(text)
    if (encoded.morse.isEmpty()) return emptyList()
    return pulsesForMorse(encoded.morse, wpm)
}

fun pulsesForPattern(pattern: String, wpm: Int): List<MorsePulse> {
    val unit = morseUnitMs(wpm)
    return buildList { appendPattern(this, pattern, unit, 0) }
}

fun pulsesForMorse(morse: String, wpm: Int): List<MorsePulse> {
    val unit = morseUnitMs(wpm)
    val words = morse.trim().split("/").map { it.trim() }.filter { it.isNotEmpty() }
    return buildList {
        words.forEachIndexed { wi, word ->
            val letters = word.split(Regex("\\s+")).filter { it.isNotEmpty() }
            letters.forEachIndexed { li, pattern ->
                val gap = when {
                    li < letters.lastIndex -> 3
                    wi < words.lastIndex -> 7
                    else -> 0
                }
                appendPattern(this, pattern, unit, gap)
            }
        }
    }
}

private fun appendPattern(out: MutableList<MorsePulse>, pattern: String, unit: Long, gapAfter: Int) {
    val marks = pattern.filter { it == '.' || it == '-' }
    marks.forEachIndexed { index, symbol ->
        out.add(MorsePulse(true, unit * if (symbol == '-') 3 else 1))
        val gap = if (index < marks.lastIndex) 1 else gapAfter
        if (gap > 0) out.add(MorsePulse(false, unit * gap))
    }
}
