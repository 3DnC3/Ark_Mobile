package com.example.arkmobile.identify

import java.util.Locale

/**
 * Guided photographic views for multi-photo plant identification.
 *
 * Weights reflect relative diagnostic power for species-level separation
 * when a view is clearly photographed; they are NOT probabilities and are
 * adjusted by image quality in [MultiPhotoFusion].
 */
enum class PlantViewType(
    val displayName: String,
    val requirementLabel: String,
    val guidance: String,
    val shortTip: String,
    val diagnosticWeight: Double,
    val requiredIfAvailable: Boolean = false,
) {
    WHOLE_PLANT(
        displayName = "Whole Plant",
        requirementLabel = "Recommended (if available)",
        guidance = "Photograph the entire plant to show its overall shape and growth pattern — whether it is a tree, shrub, vine, grass, ground cover, or herbaceous plant.",
        shortTip = "Step back slightly and keep the plant centered against its background.",
        diagnosticWeight = 0.85,
        requiredIfAvailable = true,
    ),
    LEAVES(
        displayName = "Leaves",
        requirementLabel = "Recommended",
        guidance = "Photograph one or more leaves clearly. Show leaf shape, edges (smooth, toothed, or lobed), veins, arrangement, and attachment to the stem if possible.",
        shortTip = "Fill most of the frame with the leaf; hold steady for sharp edges.",
        diagnosticWeight = 1.15,
    ),
    FLOWERS(
        displayName = "Flowers",
        requirementLabel = "Optional, if present",
        guidance = "Only photograph flowers if they are actually present on the plant. Move close enough to show petal structure, color, center, and cluster arrangement.",
        shortTip = "Skip this step if the plant has no flowers right now.",
        diagnosticWeight = 1.45,
    ),
    FRUIT_SEEDS(
        displayName = "Fruit or Seeds",
        requirementLabel = "Optional, if present",
        guidance = "Only photograph fruit, seeds, berries, or cones if they are present. Show their shape, size, color, and how they hang or cluster.",
        shortTip = "Skip this step if no fruit, seeds, or berries are present.",
        diagnosticWeight = 1.30,
    ),
    STEM_BARK(
        displayName = "Stem or Bark",
        requirementLabel = "Optional, if useful",
        guidance = "Photograph the stem, bark, or trunk when it shows useful traits such as texture, hairs, thorns, milky sap, color, or branching.",
        shortTip = "Skip this step if the stem or bark is hidden or unremarkable.",
        diagnosticWeight = 0.90,
    ),
    ;

    companion object {
        fun fromName(name: String?): PlantViewType =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: WHOLE_PLANT
    }
}

/** Specific photographic defects detected before or during identification. */
enum class QualityIssue(val shortLabel: String) {
    BLURRY("Blurry / out of focus"),
    TOO_DARK("Too dark"),
    OVEREXPOSED("Overexposed"),
    TOO_FAR("Subject too far / small"),
    LOW_CONTRAST("Low contrast / obscured"),
    UNREADABLE("Could not read image"),
}

/** Image quality assessment for a single captured photograph. */
data class PhotoQualityReport(
    val viewType: PlantViewType,
    val issues: List<QualityIssue>,
    /** Variance of the discrete Laplacian on the central region (higher = sharper). */
    val blurScore: Double,
    /** Mean perceived luminance in 0..255. */
    val meanBrightness: Double,
    /** Fraction of pixels near black (< 25). */
    val darkFraction: Double,
    /** Fraction of pixels blown out (> 240). */
    val brightFraction: Double,
    /** Standard deviation of luminance across the frame. */
    val contrastStdDev: Double,
    /** Ratio of central sharpness/detail to border detail (proxy for subject framing). */
    val centerFocusRatio: Double,
    /** Overall usable quality score in 0..1. */
    val overallScore: Double,
    /** Human-readable guidance tailored to [viewType] and [issues]. */
    val guidance: String?,
) {
    val isUsable: Boolean
        get() = QualityIssue.UNREADABLE !in issues && overallScore >= 0.30

    val needsRetake: Boolean
        get() = issues.isNotEmpty()
}

/** One photograph attached to an identification session. */
data class CapturedPlantPhoto(
    val viewType: PlantViewType,
    val path: String,
    val qualityReport: PhotoQualityReport? = null,
    val skipped: Boolean = false,
)

/** Common habitat tags for optional context. Never excludes species. */
enum class PlantHabitat(val label: String, val searchTerms: List<String>) {
    WOODLAND("Woodland / Forest", listOf("woodland", "forest", "woods", "shaded", "understory")),
    FIELD("Field / Meadow", listOf("field", "meadow", "grassland", "prairie", "pasture", "open")),
    WETLAND("Wetland / Marsh", listOf("wetland", "marsh", "swamp", "bog", "stream", "pond", "moist", "damp")),
    ROADSIDE("Roadside / Trail", listOf("roadside", "trail", "path", "fence", "hedge", "edge")),
    DISTURBED("Disturbed ground", listOf("disturbed", "waste", "yard", "lawn", "empty lot", "rubble", "cultivated")),
    COASTAL("Coastal / Shore", listOf("coastal", "coast", "beach", "dune", "salt", "shore")),
    DESERT("Dry / Arid", listOf("desert", "arid", "dry", "sandy", "rocky")),
    MOUNTAIN("Mountain / Alpine", listOf("mountain", "alpine", "montane", "slope", "high elevation")),
    GARDEN("Garden / Cultivated", listOf("garden", "cultivated", "ornamental", "planted", "farm")),
    ;

    companion object {
        fun fromName(name: String?): PlantHabitat? =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }
}

/** Season / approximate time of year for optional context. */
enum class PlantSeason(val label: String, val searchTerms: List<String>) {
    SPRING("Spring", listOf("spring", "march", "april", "may")),
    SUMMER("Summer", listOf("summer", "june", "july", "august")),
    AUTUMN("Autumn / Fall", listOf("autumn", "fall", "september", "october", "november")),
    WINTER("Winter", listOf("winter", "december", "january", "february")),
    WET("Wet season", listOf("wet season", "rainy", "monsoon")),
    DRY("Dry season", listOf("dry season", "drought")),
    ;

    companion object {
        fun fromName(name: String?): PlantSeason? =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }
}

/**
 * Optional geographic and environmental context supplied by the user.
 * Used only for gentle ranking support and explanatory notes — never to
 * exclude introduced, cultivated, or unexpected species.
 */
data class PlantContext(
    val region: String = "",
    val habitat: PlantHabitat? = null,
    val season: PlantSeason? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
) {
    fun isEmpty(): Boolean =
        region.isBlank() && habitat == null && season == null &&
            (latitude == null || longitude == null)

    fun hasCoordinates(): Boolean = latitude != null && longitude != null

    fun summaryLine(): String {
        val parts = mutableListOf<String>()
        if (region.isNotBlank()) parts += region.trim()
        if (latitude != null && longitude != null) {
            parts += String.format(Locale.US, "%.2f, %.2f", latitude, longitude)
        }
        habitat?.let { parts += it.label }
        season?.let { parts += it.label }
        return parts.joinToString(" · ")
    }

    /** Tokens extracted from region/habitat/season for gentle botanical-text matching. */
    fun matchingTerms(): List<String> {
        val out = mutableListOf<String>()
        if (region.isNotBlank()) {
            region.lowercase()
                .split(Regex("[^\\p{L}]+"))
                .filter { it.length >= 3 }
                .forEach { out += it }
        }
        habitat?.searchTerms?.let { out += it }
        season?.searchTerms?.let { out += it }
        return out.distinct()
    }
}
