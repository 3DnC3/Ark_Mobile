package com.example.arkmobile.library

import com.example.arkmobile.storage.StorageCapacity
import com.example.arkmobile.storage.VolumeCapacity

/**
 * One downloadable entry in the curated ZIM library: a display title and the
 * published Kiwix URL as listed. Downloads never trust this URL blindly —
 * the newest file for the entry's pattern is resolved from the collection
 * folder index first, then HEAD-verified (size/type, `.sha256` sidecar when
 * present) and reserve-checked before anything transfers.
 */
data class CuratedZim(
    val title: String,
    val url: String,
) {
    val fileName: String get() = url.substringAfterLast('/')

    /** Collection folder on the Kiwix mirror, e.g. `stack_exchange`. */
    val folder: String
        get() = url.removePrefix("https://download.kiwix.org/zim/")
            .substringBefore('/')

    /**
     * Filename pattern prefix identifying this entry across editions, e.g.
     * `wikipedia_en_medicine_maxi_`. A newer edition keeps the same prefix
     * with a newer `_yyyy-MM` date.
     */
    val prefix: String
        get() = fileName.removeSuffix(".zim")
            .replace(Regex("""_\d{4}-\d{2}$"""), "") + "_"

    val listedDate: String? get() = WikipediaTiers.dateOfFileName(fileName)
}

data class ResolvedCurated(
    val entry: CuratedZim,
    val resolvedFileName: String,
    val resolvedUrl: String,
    /** Exact size from HEAD, or 0 when the server did not report one. */
    val sizeBytes: Long,
    /** `.sha256` sidecar URL when the mirror publishes one, else "". */
    val sha256Url: String,
)

data class CuratedCard(
    val entry: CuratedZim,
    val resolved: ResolvedCurated?,
    val state: WikipediaTierState,
    val requiredNowBytes: Long,
    val reason: String,
)

/**
 * Fixed curated ZIM library replacing free-form catalog search. Titles and
 * base URLs are the published list; everything size/date/checksum related is
 * resolved live per pattern, so a newer edition on the mirror is picked up
 * (and offered as an update) without an app update.
 */
object CuratedZimCatalog {

    val zimEntries: List<CuratedZim> = listOf(
        CuratedZim("Medical Library", "https://download.kiwix.org/zim/other/zimgit-medicine_en_2024-08.zim"),
        CuratedZim("NHS Medicines A-Z", "https://download.kiwix.org/zim/zimit/nhs.uk_en_medicines_2025-12.zim"),
        CuratedZim("Military Medicine", "https://download.kiwix.org/zim/zimit/irp.fas.org_en_military-medicine_2026-10.zim"),
        CuratedZim("CDC Health Information", "https://download.kiwix.org/zim/zimit/wwwnc.cdc.gov_en_all_2024-11.zim"),
        CuratedZim("MedlinePlus", "https://download.kiwix.org/zim/zimit/medlineplus.gov_en_all_2025-01.zim"),
        CuratedZim("Wikipedia Medicine", "https://download.kiwix.org/zim/wikipedia/wikipedia_en_medicine_maxi_2026-10.zim"),
        CuratedZim("LibrePathology", "https://download.kiwix.org/zim/other/librepathology_en_all_maxi_2026-09.zim"),
        CuratedZim("LibreTexts Medicine", "https://download.kiwix.org/zim/libretexts/libretexts.org_en_med_2025-01.zim"),
        CuratedZim("Wikipedia Full", "https://download.kiwix.org/zim/wikipedia/wikipedia_en_all_nopic_2026-10.zim"),
        CuratedZim("Gardening Stack Exchange", "https://download.kiwix.org/zim/stack_exchange/gardening.stackexchange.com_en_all_2026-10.zim"),
        CuratedZim("Gutenberg Agriculture", "https://download.kiwix.org/zim/gutenberg/gutenberg_en_lcc-s_2026-03.zim"),
        CuratedZim("Wikibooks", "https://download.kiwix.org/zim/wikibooks/wikibooks_en_all_nopic_2026-10.zim"),
        CuratedZim("Water Treatment Library", "https://download.kiwix.org/zim/other/zimgit-water_en_2024-08.zim"),
        CuratedZim("Post Disaster Resource Library", "https://download.kiwix.org/zim/other/zimgit-post-disaster_en_2024-05.zim"),
        CuratedZim("CD3WD Appropriate Technology", "https://download.kiwix.org/zim/zimit/cd3wdproject.org_en_all_2025-11.zim"),
        CuratedZim("Food Preparation Library", "https://download.kiwix.org/zim/other/zimgit-food-preparation_en_2025-04.zim"),
        CuratedZim("Cooking Stack Exchange", "https://download.kiwix.org/zim/stack_exchange/cooking.stackexchange.com_en_all_2026-10.zim"),
        CuratedZim("FOSS Cooking", "https://download.kiwix.org/zim/zimit/foss.cooking_en_all_2026-11.zim"),
        CuratedZim("Based Cooking", "https://download.kiwix.org/zim/zimit/based.cooking_en_all_2026-08.zim"),
        CuratedZim("Learning Self-Reliance", "https://download.kiwix.org/zim/videos/lrnselfreliance_en_all_2026-06.zim"),
        CuratedZim("The Great Outdoors", "https://download.kiwix.org/zim/stack_exchange/outdoors.stackexchange.com_en_all_2026-10.zim"),
        CuratedZim("Woodworking Stack Exchange", "https://download.kiwix.org/zim/stack_exchange/woodworking.stackexchange.com_en_all_2026-10.zim"),
        CuratedZim("Hundred Rabbits", "https://download.kiwix.org/zim/zimit/100r.co_en_all_2026-11.zim"),
        CuratedZim("Electronics Stack Exchange", "https://download.kiwix.org/zim/stack_exchange/electronics.stackexchange.com_en_all_2026-10.zim"),
        CuratedZim("DIY Stack Exchange", "https://download.kiwix.org/zim/stack_exchange/diy.stackexchange.com_en_all_2026-10.zim"),
        CuratedZim("Arduino Stack Exchange", "https://download.kiwix.org/zim/stack_exchange/arduino.stackexchange.com_en_all_2026-10.zim"),
        CuratedZim("Amateur Radio Stack Exchange", "https://download.kiwix.org/zim/stack_exchange/ham.stackexchange.com_en_all_2026-10.zim"),
        CuratedZim("iFixit Repair Guides", "https://download.kiwix.org/zim/ifixit/ifixit_en_all_2025-12.zim"),
        CuratedZim("Motor Vehicle Maintenance", "https://download.kiwix.org/zim/stack_exchange/mechanics.stackexchange.com_en_all_2026-10.zim"),
        CuratedZim("Library of Knots", "https://download.kiwix.org/zim/other/zimgit-knots_en_2024-08.zim"),
        CuratedZim("Wikivoyage", "https://download.kiwix.org/zim/wikivoyage/wikivoyage_en_all_nopic_2026-03.zim"),
        CuratedZim("Wikiversity", "https://download.kiwix.org/zim/wikiversity/wikiversity_en_all_maxi_2026-11.zim"),
        CuratedZim("LibreTexts Biology", "https://download.kiwix.org/zim/libretexts/libretexts.org_en_bio_2025-01.zim"),
        CuratedZim("LibreTexts Chemistry", "https://download.kiwix.org/zim/libretexts/libretexts.org_en_chem_2025-01.zim"),
        CuratedZim("LibreTexts Physics", "https://download.kiwix.org/zim/libretexts/libretexts.org_en_phys_2026-01.zim"),
        CuratedZim("LibreTexts Engineering", "https://download.kiwix.org/zim/libretexts/libretexts.org_en_eng_2025-01.zim"),
    )

    fun folders(): List<String> = zimEntries.map { it.folder }.distinct()

    fun indexUrl(folder: String): String = "https://download.kiwix.org/zim/$folder/"

    private val zimHref = Regex("""href="([^"?]+\.zim)"""", RegexOption.IGNORE_CASE)

    /** Newest `.zim` filename in a folder-index [indexHtml] matching [prefix]. */
    fun newestInIndex(prefix: String, indexHtml: String): String? {
        val names = zimHref.findAll(indexHtml)
            .map { it.groupValues[1].substringAfterLast('/') }
            .filter { it.startsWith(prefix, ignoreCase = true) }
            .toList()
        return names.maxWithOrNull(
            compareBy<String> { WikipediaTiers.dateOfFileName(it).orEmpty() }.thenBy { it },
        )
    }

    fun newestUrlFor(entry: CuratedZim, indexHtml: String?): String {
        val newest = indexHtml?.let { newestInIndex(entry.prefix, it) }
        return if (newest != null) {
            "https://download.kiwix.org/zim/${entry.folder}/$newest"
        } else {
            entry.url
        }
    }

    /** Newest locally installed file for [prefix] among [fileNames], or null. */
    fun installedFor(prefix: String, fileNames: Collection<String>): String? {
        val matches = fileNames
            .map { it.substringAfterLast('/') }
            .filter { it.startsWith(prefix, ignoreCase = true) }
        return matches.maxWithOrNull(
            compareBy<String> { WikipediaTiers.dateOfFileName(it).orEmpty() }.thenBy { it },
        )
    }

    /** True when an installed file for [prefix] is older than [resolvedFileName]. */
    fun isUpdateAvailable(prefix: String, fileNames: Collection<String>, resolvedFileName: String): Boolean {
        val installed = installedFor(prefix, fileNames) ?: return false
        if (installed == resolvedFileName) return false
        val installedDate = WikipediaTiers.dateOfFileName(installed).orEmpty()
        val resolvedDate = WikipediaTiers.dateOfFileName(resolvedFileName).orEmpty()
        return resolvedDate > installedDate
    }

    /**
     * Evaluates one curated card. Mirrors the Wikipedia-tier rules: peak
     * space (new archive downloads while any old edition is still present)
     * must fit under the 5% reserve; a newer resolved edition of an installed
     * pattern is an update.
     */
    fun evaluate(
        entry: CuratedZim,
        resolved: ResolvedCurated?,
        installedFileNames: Collection<String>,
        capacity: VolumeCapacity?,
        partialBytesForFile: (String) -> Long,
        downloadStateForFile: (String) -> WikipediaTierState?,
    ): CuratedCard {
        if (resolved == null) {
            // A file downloaded in the past is already on disk: show it as
            // installed even before the catalog curation resolves this entry.
            val installed = installedFor(entry.prefix, installedFileNames)
            if (installed != null) {
                return CuratedCard(entry, null, WikipediaTierState.ALREADY_INSTALLED, 0L, "Installed.")
            }
            return CuratedCard(entry, null, WikipediaTierState.NOT_IN_CATALOG, 0L, "Not available on the server right now.")
        }
        val downloadState = downloadStateForFile(resolved.resolvedFileName)
        if (downloadState == WikipediaTierState.DOWNLOADING || downloadState == WikipediaTierState.FAILED) {
            return CuratedCard(
                entry, resolved, downloadState,
                StorageCapacity.requiredNow(resolved.sizeBytes, partialBytesForFile(resolved.resolvedFileName)),
                if (downloadState == WikipediaTierState.DOWNLOADING) "Downloading." else "Last download failed — retry available.",
            )
        }
        val installed = installedFor(entry.prefix, installedFileNames)
        if (installed != null && installed == resolved.resolvedFileName) {
            return CuratedCard(entry, resolved, WikipediaTierState.ALREADY_INSTALLED, 0L, "Installed.")
        }
        val required = StorageCapacity.requiredNow(
            resolved.sizeBytes,
            partialBytesForFile(resolved.resolvedFileName),
        )
        if (resolved.sizeBytes <= 0L) {
            return CuratedCard(
                entry, resolved, WikipediaTierState.AVAILABLE, required,
                "Size verified before download.",
            )
        }
        val fits = capacity != null && capacity.canFit(required)
        if (!fits) {
            val reason = if (capacity?.belowReserve == true) {
                "Less than the mandatory 5% free-storage reserve is available."
            } else {
                "Needs the 5% free-storage reserve to stay intact."
            }
            return CuratedCard(entry, resolved, WikipediaTierState.INSUFFICIENT_STORAGE, required, reason)
        }
        val reason = when {
            installed == null -> "Not installed."
            isUpdateAvailable(entry.prefix, installedFileNames, resolved.resolvedFileName) -> "Update available."
            else -> "Replaces the installed edition."
        }
        val state = if (reason == "Update available.") {
            WikipediaTierState.UPDATE_AVAILABLE
        } else {
            WikipediaTierState.AVAILABLE
        }
        return CuratedCard(entry, resolved, state, required, reason)
    }
}
