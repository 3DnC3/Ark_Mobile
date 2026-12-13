package com.example.arkmobile.identify

/** Where a [VisionDescription] came from. Caps confidence in IdentifyScoring. */
enum class DescriberSource {
    /** Structured description from the on-device vision LLM. */
    VISION_MODEL,

    /** BioCLIP 2.5 Mobile zero-shot species candidates (primary for plants). */
    BIOCLIP,

    /** ML Kit image labels (fallback when no vision model is available). */
    ML_LABELS,

    /** Text typed by the user (no photo analysis). */
    USER_TEXT,
}

enum class SubjectKind { PLANT, PILL, OTHER, UNCLEAR }

/**
 * Structured textual description of a photo's main subject, produced either
 * by the vision LLM or (fallback) from ML Kit labels. Every field is
 * best-effort: blank means "not visible / not provided".
 */
data class VisionDescription(
    val kind: SubjectKind = SubjectKind.OTHER,
    val name: String = "",
    val color: String = "",
    val shape: String = "",
    val size: String = "",
    val markings: String = "",
    val text: String = "",
    val unclear: Boolean = false,
    val source: DescriberSource = DescriberSource.VISION_MODEL,
    /**
     * Runner-up candidate names (BioCLIP top-2..top-5). Deliberately NOT
     * part of [searchText]: the first search round uses [name] alone, and
     * the alternates become deepening-round candidate queries instead, so
     * five competing species names never dilute the primary query.
     */
    val alternates: List<String> = emptyList(),
) {
    /** True when there is nothing usable to search with. */
    fun isBlank(): Boolean =
        name.isBlank() && color.isBlank() && shape.isBlank() &&
            size.isBlank() && markings.isBlank() && text.isBlank()

    /** One search query combining every observed feature. */
    fun searchText(extra: String = ""): String =
        listOf(name, color, shape, size, markings, text, extra)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")

    /** Human-readable feature lines for the result message. */
    fun displayLines(): List<String> =
        listOf(
            "Name (tentative)" to name,
            "Color" to color,
            "Shape" to shape,
            "Size" to size,
            "Markings" to markings,
            "Visible text" to text,
        ).filter { it.second.isNotBlank() }
            .map { (label, value) -> "$label: $value" }

    /** True when this looks like a pill/medicine (drives the medical disclaimer). */
    fun looksLikeMedicine(): Boolean {
        if (kind == SubjectKind.PILL) return true
        val haystack = lowercaseHaystack()
        return MEDICINE_WORDS.any { it in haystack }
    }

    private fun lowercaseHaystack(): String =
        listOf(name, shape, markings, text).joinToString(" ").lowercase()

    private companion object {
        val MEDICINE_WORDS = setOf("pill", "tablet", "capsule", "medicine", "medication", "drug")
    }
}

/**
 * Parses the vision model's field-per-line reply (see
 * [IdentifyConfig.DESCRIBE_PROMPT]) into a [VisionDescription]. Tolerant of
 * prose around the fields and of missing fields.
 */
object VisionDescriptionParser {

    // Horizontal whitespace only around the colon: with \s* an empty field
    // ("NAME:") would swallow the next line as its value.
    private val fieldPattern = Regex("(?im)^[ \\t]*([A-Z]+)[ \\t]*:[ \\t]*(.*)$")
    private val knownFields = setOf("KIND", "NAME", "COLOR", "SHAPE", "SIZE", "MARKINGS", "TEXT", "UNCLEAR")

    fun parse(raw: String): VisionDescription {
        val fields = mutableMapOf<String, String>()
        for (match in fieldPattern.findAll(raw)) {
            val key = match.groupValues[1].uppercase()
            if (key in knownFields && key !in fields) {
                fields[key] = match.groupValues[2].trim()
            }
        }
        // The model sometimes writes placeholders instead of leaving fields
        // empty; normalize them out so they never pollute search terms.
        val clean = fields.mapValues { (_, value) ->
            val trimmed = value.trim()
            if (trimmed.lowercase() in PLACEHOLDERS) "" else trimmed
        }
        val kindText = clean["KIND"].orEmpty().lowercase()
        val kind = when {
            "pill" in kindText || "tablet" in kindText || "capsule" in kindText ||
                "medicine" in kindText -> SubjectKind.PILL
            "plant" in kindText -> SubjectKind.PLANT
            "unclear" in kindText || "unknown" in kindText -> SubjectKind.UNCLEAR
            else -> SubjectKind.OTHER
        }
        val unclear = fields["UNCLEAR"].orEmpty().lowercase().startsWith("y") ||
            kind == SubjectKind.UNCLEAR
        return VisionDescription(
            kind = kind,
            name = clean["NAME"].orEmpty(),
            color = clean["COLOR"].orEmpty(),
            shape = clean["SHAPE"].orEmpty(),
            size = clean["SIZE"].orEmpty(),
            markings = clean["MARKINGS"].orEmpty(),
            text = clean["TEXT"].orEmpty(),
            unclear = unclear,
            source = DescriberSource.VISION_MODEL,
        )
    }

    private val PLACEHOLDERS = setOf(
        "", "blank", "none", "n/a", "na", "unknown", "not visible",
        "not seen", "cannot see", "can't see", "illegible", "-", "null",
    )
}
