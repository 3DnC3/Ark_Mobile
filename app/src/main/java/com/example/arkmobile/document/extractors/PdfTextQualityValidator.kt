package com.example.arkmobile.document.extractors

/**
 * Conservative PDF output checks. Empty and image-only pages are handled as page markers by
 * [PdfExtractor]; nonempty text with a large proportion of C0/C1 controls is rejected.
 */
internal object PdfTextQualityValidator {
    private const val MAX_CONTROL_RATIO = 0.02
    private const val REPLACEMENT_CHARACTER = 0xFFFD

    data class Assessment(
        val meaningfulCharacterCount: Long,
        val nonWhitespaceCharacterCount: Long,
        val controlCharacterCount: Long,
        val replacementCharacterCount: Long,
    ) {
        val isControlHeavy: Boolean
            get() = controlCharacterCount > 0 &&
                controlCharacterCount.toDouble() / nonWhitespaceCharacterCount.coerceAtLeast(1L) >
                MAX_CONTROL_RATIO

        val isUnreadable: Boolean
            get() = isControlHeavy || replacementCharacterCount > 0
    }

    fun assess(text: String): Assessment {
        var meaningful = 0L
        var nonWhitespace = 0L
        var controls = 0L
        var replacements = 0L
        var offset = 0

        while (offset < text.length) {
            val codePoint = text.codePointAt(offset)
            offset += Character.charCount(codePoint)

            if (Character.isWhitespace(codePoint)) continue
            nonWhitespace += 1
            if (Character.isLetterOrDigit(codePoint)) meaningful += 1
            if (Character.isISOControl(codePoint)) controls += 1
            if (codePoint == REPLACEMENT_CHARACTER) replacements += 1
        }

        return Assessment(
            meaningfulCharacterCount = meaningful,
            nonWhitespaceCharacterCount = nonWhitespace,
            controlCharacterCount = controls,
            replacementCharacterCount = replacements,
        )
    }
}
