package com.example.arkmobile.library

import com.example.arkmobile.storage.StorageCapacity
import com.example.arkmobile.storage.VolumeCapacity

/**
 * Tier assignment for the English Wikipedia collection.
 *
 * Tiers are cumulative by *article set* and are realised as replacement
 * downloads, never additive ones: `top` is a subset of `top1m`, which is a
 * subset of `all`. Exactly one Wikipedia ZIM for the collection is installed
 * at a time; moving up a tier downloads the larger archive, validates it,
 * atomically swaps it in, then removes the smaller one.
 *
 * Only filename *patterns* live here. Sizes, URLs, dates and checksums are
 * always resolved from the live Kiwix OPDS catalog at runtime.
 */
enum class WikipediaTier(
    val key: String,
    /** Filename prefix identifying this tier's archive for the collection. */
    val filePrefix: String,
) {
    ESSENTIAL("essential", "wikipedia_en_top_mini_"),
    STANDARD("standard", "wikipedia_en_top1m_mini_"),
    COMPREHENSIVE("comprehensive", "wikipedia_en_all_maxi_");

    /** Cumulative rank: higher includes everything in lower tiers. */
    val rank: Int get() = ordinal

    companion object {
        fun byKey(key: String): WikipediaTier? = entries.firstOrNull { it.key == key }
        fun byFileName(fileName: String): WikipediaTier? =
            entries.firstOrNull { fileName.startsWith(it.filePrefix, ignoreCase = true) }
    }
}

enum class WikipediaTierState {
    AVAILABLE,
    INSUFFICIENT_STORAGE,
    ALREADY_INSTALLED,
    UPDATE_AVAILABLE,
    DOWNLOADING,
    FAILED,
    NOT_IN_CATALOG,
}

data class WikipediaTierCard(
    val tier: WikipediaTier,
    val entry: KiwixEntry?,
    val state: WikipediaTierState,
    /** Additional bytes needed now (file size minus any resumable partial). */
    val requiredNowBytes: Long,
    val reason: String,
)

object WikipediaTiers {

    const val COLLECTION_ID = "wikipedia_en"
    const val LANGUAGE_ENG = "eng"
    const val CATALOG_CATEGORY = "wikipedia"

    fun fileNameOf(entry: KiwixEntry): String =
        entry.downloadUrl.substringAfterLast('/').removeSuffix(".meta4").removeSuffix(".META4")

    private val dateRegex = Regex("""_(\d{4}-\d{2})(?:-\d{2})?\.zim(?:\.meta4)?$""", RegexOption.IGNORE_CASE)

    /** Publication date (`yyyy-MM`) embedded in a dated ZIM filename, or null. */
    fun dateOfFileName(fileName: String): String? =
        dateRegex.find(fileName.substringAfterLast('/'))?.groupValues?.getOrNull(1)

    fun tierOfFileName(fileName: String): WikipediaTier? =
        WikipediaTier.byFileName(fileName.substringAfterLast('/'))

    fun isTierFile(fileName: String): Boolean = tierOfFileName(fileName) != null

    /**
     * Newest catalog entry per tier. "Newest" is the filename publication
     * date, then the catalog `updated` stamp, then the larger size.
     */
    fun resolve(entries: List<KiwixEntry>): Map<WikipediaTier, KiwixEntry> {
        val byTier = mutableMapOf<WikipediaTier, KiwixEntry>()
        for (entry in entries) {
            val tier = tierOfFileName(fileNameOf(entry)) ?: continue
            val current = byTier[tier]
            if (current == null || isNewer(entry, current)) byTier[tier] = entry
        }
        return byTier
    }

    fun isNewer(candidate: KiwixEntry, current: KiwixEntry): Boolean {
        val candidateDate = dateOfFileName(fileNameOf(candidate)).orEmpty()
        val currentDate = dateOfFileName(fileNameOf(current)).orEmpty()
        if (candidateDate != currentDate) return candidateDate > currentDate
        if (candidate.updated != current.updated) return candidate.updated > current.updated
        return candidate.sizeBytes > current.sizeBytes
    }

    /** True when [installedFileName] and [catalogEntry] are the same tier and the catalog file is newer. */
    fun isUpdateAvailable(installedFileName: String, catalogEntry: KiwixEntry): Boolean {
        val installedTier = tierOfFileName(installedFileName) ?: return false
        val catalogTier = tierOfFileName(fileNameOf(catalogEntry)) ?: return false
        if (installedTier != catalogTier) return false
        if (installedFileName == fileNameOf(catalogEntry)) return false
        val installedDate = dateOfFileName(installedFileName).orEmpty()
        val catalogDate = dateOfFileName(fileNameOf(catalogEntry)).orEmpty()
        return catalogDate > installedDate
    }

    /**
     * The currently installed Wikipedia archive: the highest tier present,
     * newest date within it. Null when none of the collection is installed.
     */
    fun currentInstalled(fileNames: Collection<String>): String? {
        val tierFiles = fileNames.mapNotNull { name ->
            val tier = tierOfFileName(name) ?: return@mapNotNull null
            name.substringAfterLast('/') to tier
        }
        if (tierFiles.isEmpty()) return null
        return tierFiles.maxWithOrNull(
            compareBy<Pair<String, WikipediaTier>> { it.second.rank }
                .thenBy { dateOfFileName(it.first).orEmpty() }
                .thenBy { it.first },
        )?.first
    }

    /**
     * Evaluates one tier card for display/selection.
     *
     * [partialBytesForFile] returns the resumable partial size for a catalog
     * filename (0 when none). An in-progress or failed download for the
     * tier's file takes precedence over storage/availability states.
     */
    fun evaluate(
        tier: WikipediaTier,
        entry: KiwixEntry?,
        installedFileName: String?,
        capacity: VolumeCapacity?,
        partialBytesForFile: (String) -> Long,
        downloadStateForFile: (String) -> WikipediaTierState?,
    ): WikipediaTierCard {
        if (entry == null) {
            return WikipediaTierCard(tier, null, WikipediaTierState.NOT_IN_CATALOG, 0L, "Not in the current catalog.")
        }
        val fileName = fileNameOf(entry)
        val downloading = downloadStateForFile(fileName)
        if (downloading == WikipediaTierState.DOWNLOADING || downloading == WikipediaTierState.FAILED) {
            val partial = partialBytesForFile(fileName)
            return WikipediaTierCard(
                tier, entry, downloading,
                StorageCapacity.requiredNow(entry.sizeBytes, partial),
                if (downloading == WikipediaTierState.DOWNLOADING) "Downloading." else "Last download failed — retry available.",
            )
        }
        if (installedFileName != null) {
            val installedBase = installedFileName.substringAfterLast('/')
            if (installedBase == fileName) {
                return WikipediaTierCard(tier, entry, WikipediaTierState.ALREADY_INSTALLED, 0L, "Installed.")
            }
            if (isUpdateAvailable(installedBase, entry)) {
                val required = StorageCapacity.requiredNow(entry.sizeBytes, partialBytesForFile(fileName))
                val fits = capacity != null && capacity.canFit(required)
                return WikipediaTierCard(
                    tier, entry,
                    if (fits) WikipediaTierState.UPDATE_AVAILABLE else WikipediaTierState.INSUFFICIENT_STORAGE,
                    required,
                    if (fits) "Update available." else insufficientReason(capacity, required),
                )
            }
        }
        val required = StorageCapacity.requiredNow(entry.sizeBytes, partialBytesForFile(fileName))
        // Unknown published size: selectable; the queue verifies the real
        // size with HEAD and re-checks storage before transferring.
        if (entry.sizeBytes <= 0L) {
            return WikipediaTierCard(tier, entry, WikipediaTierState.AVAILABLE, required, "Size not published — verified before download.")
        }
        val fits = capacity != null && capacity.canFit(required)
        if (!fits) {
            return WikipediaTierCard(tier, entry, WikipediaTierState.INSUFFICIENT_STORAGE, required, insufficientReason(capacity, required))
        }
        val reason = when {
            installedFileName == null -> "Not installed."
            (tierOfFileName(installedFileName)?.rank ?: -1) > tier.rank -> "Replaces the installed higher tier."
            (tierOfFileName(installedFileName)?.rank ?: -1) == tier.rank -> "Replaces the installed archive."
            else -> "Includes all lower-tier articles."
        }
        return WikipediaTierCard(tier, entry, WikipediaTierState.AVAILABLE, required, reason)
    }

    private fun insufficientReason(capacity: VolumeCapacity?, required: Long): String {
        if (capacity == null) return "Storage capacity could not be read."
        return if (capacity.belowReserve) {
            "Less than the mandatory 5% free-storage reserve is available."
        } else {
            "Needs the 5% free-storage reserve to stay intact."
        }
    }

    /** Cumulative ordering guarantee: each tier's rank exceeds every lower tier's. */
    fun isCumulative(): Boolean =
        WikipediaTier.entries.zipWithNext().all { (lower, higher) -> higher.rank == lower.rank + 1 }
}
