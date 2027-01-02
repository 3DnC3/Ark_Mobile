package com.example.arkmobile.library

import java.text.Normalizer

/**
 * Decides which libzim hit belongs to a BioCLIP scientific name.
 *
 * A shared epithet is not a match: "Phaenocoma prolifera" must not select
 * "Ampelopteris prolifera". Comparison ignores capitalization, Unicode
 * normalization, and diacritics. The complete binomial is still required.
 * The hit keeps the title libzim returned.
 * Common names are read only from the article title or from an explicit
 * alias line in that article.
 */
object PlantArticleMatch {

    private val tokenSplit = Regex("[^\\p{L}\\p{N}]+")
    private val marks = Regex("\\p{M}+")
    private val aliasLine = Regex(
        """(?im)^[ \t]*(?:common names?|also known as|other names?|aliases|synonyms?)\s*:\s*(.+)$""",
    )
    private val aliasSplit = Regex("""\s*[,—–|;/]\s*|\s+-\s+|[()]""")
    private val aliasListSplit = Regex("""\s*[,;]\s*""")

    fun binomialTokens(name: String): List<String> =
        foldKey(name).split(tokenSplit).filter { it.isNotEmpty() }

    fun sameName(left: String, right: String): Boolean {
        val a = binomialTokens(left)
        val b = binomialTokens(right)
        return a.isNotEmpty() && a == b
    }

    /** Every token of [scientific] appears as a whole word in [title]. */
    fun titleContainsName(title: String, scientific: String): Boolean {
        val tokens = binomialTokens(scientific)
        if (tokens.isEmpty() || title.isBlank()) return false
        val folded = foldKey(title)
        return tokens.all { token -> wholeWord(token).containsMatchIn(folded) }
    }

    fun titleStartsWithName(title: String, scientific: String): Boolean {
        val tokens = binomialTokens(scientific)
        if (tokens.isEmpty()) return false
        val titleTokens = binomialTokens(title)
        if (titleTokens.size < tokens.size) return false
        return titleTokens.subList(0, tokens.size) == tokens
    }

    /**
     * Title-index prefixes for one binomial. libzim's title list is
     * case- and diacritic-sensitive, so the lookup tries the original
     * title plus a few case and diacritic forms. A genus alone is not a
     * prefix. The article title itself is never rewritten.
     */
    fun titleLookupPrefixes(scientific: String): List<String> {
        val nfc = Normalizer.normalize(scientific.trim(), Normalizer.Form.NFC)
        if (binomialTokens(nfc).size < 2) return emptyList()
        val lower = nfc.lowercase()
        val plain = foldKey(nfc)
        val plainCapitalized = plain.split(' ').joinToString(" ") { word ->
            if (word.isEmpty()) word else word.replaceFirstChar { it.uppercaseChar() }
        }
        return listOf(nfc, lower, plain, plainCapitalized, plain.uppercase()).distinct()
    }

    /**
     * A botanical family name such as Pontederiaceae. A genus or species
     * is not a family, and a one-word genus stays out of the title index.
     */
    fun isFamilyName(name: String): Boolean {
        val tokens = binomialTokens(name)
        if (tokens.size != 1) return false
        val token = tokens[0]
        return token.length >= 7 && token.endsWith("aceae")
    }

    /**
     * Title-index prefixes for one family page. Same case and diacritic
     * forms as a species title. A name that is not a family returns nothing.
     */
    fun familyLookupPrefixes(family: String): List<String> {
        val nfc = Normalizer.normalize(family.trim(), Normalizer.Form.NFC)
        if (!isFamilyName(nfc)) return emptyList()
        val lower = nfc.lowercase()
        val plain = foldKey(nfc)
        val capital = plain.replaceFirstChar { it.uppercaseChar() }
        return listOf(nfc, lower, plain, capital, plain.uppercase()).distinct()
    }

    /**
     * The title-matching hit that is most likely the species article.
     * Titles that start with the scientific name win. A shorter title wins
     * next, so a roundup page that merely mentions the name does not beat
     * the article named after it. The returned hit keeps libzim's title.
     * Several titles that only contain the name, and none that start with
     * it, are ambiguous and match nothing.
     */
    fun bestHit(hits: List<ZimHit>, scientific: String): ZimHit? {
        val matches = hits.filter { it.title.isNotBlank() && titleContainsName(it.title, scientific) }
        if (matches.isEmpty()) return null
        val starting = matches.filter { titleStartsWithName(it.title, scientific) }
        val pool = if (starting.isNotEmpty()) {
            starting
        } else if (matches.size == 1) {
            matches
        } else {
            return null
        }
        return pool.minWithOrNull(
            compareBy<ZimHit> { binomialTokens(it.title).size }
                .thenBy { hits.indexOf(it) },
        )
    }

    /** Case, compatibility, and diacritic folding for comparison only. */
    private fun foldKey(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(marks, "")
            .lowercase()

    /** Common name written beside the scientific name in the article title. */
    fun aliasesFromTitle(title: String, scientific: String): List<String> {
        val tokens = binomialTokens(scientific)
        if (tokens.isEmpty() || !titleContainsName(title, scientific)) return emptyList()
        val phrase = tokens.joinToString("\\s+") { Regex.escape(it) }
        val withoutName = Regex("(?i)$phrase").replaceFirst(title, " ")
        return cleanAliases(withoutName.split(aliasSplit), scientific)
    }

    /**
     * Aliases from one labeled line in the article text, such as
     * "Common names: dandelion, blowball". Ordinary sentences are ignored.
     */
    fun aliasesFromText(text: String, scientific: String): List<String> {
        val line = aliasLine.find(text)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (line.isEmpty()) return emptyList()
        return cleanAliases(line.split(aliasListSplit), scientific)
    }

    fun aliases(title: String, text: String, scientific: String): List<String> {
        val combined = aliasesFromTitle(title, scientific) + aliasesFromText(text, scientific)
        return combined.distinctBy { it.lowercase() }.take(MAX_ALIASES)
    }

    private fun cleanAliases(parts: List<String>, scientific: String): List<String> {
        val own = binomialTokens(scientific)
        return parts
            .map { it.trim().trim(',', '.', ':', '-', '—') }
            .filter { part ->
                val tokens = binomialTokens(part)
                part.length >= 3 && tokens.isNotEmpty() && tokens != own &&
                    part.any { it.isLetter() }
            }
            .distinctBy { it.lowercase() }
            .take(MAX_ALIASES)
    }

    private fun wholeWord(token: String): Regex =
        Regex("(?i)(?<![\\p{L}\\p{N}])${Regex.escape(token)}(?![\\p{L}\\p{N}])")

    private const val MAX_ALIASES = 6
}
