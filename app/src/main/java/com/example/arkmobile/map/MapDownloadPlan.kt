package com.example.arkmobile.map

/**
 * Which selected regions still need a basic-map download, and which storage
 * numbers are actually known. A new region's byte count stays unknown until
 * the Protomaps index is read. Nothing here invents a size.
 */
internal object MapDownloadPlan {
    data class Choice(val id: String, val installed: Boolean, val installedBytes: Long)

    fun toDownload(selected: List<Choice>): List<String> =
        selected.filter { !it.installed }.map { it.id }

    fun toUpdate(selected: List<Choice>): List<String> =
        selected.filter { it.installed }.map { it.id }

    fun toRemove(selected: List<Choice>): List<String> = toUpdate(selected)

    /**
     * Additional download bytes for this selection.
     * 0 when every selected region is already on the phone.
     * Null when any selected region has not been measured.
     */
    fun additionalDownloadBytes(selected: List<Choice>): Long? {
        if (selected.any { !it.installed }) return null
        return 0L
    }

    fun installedBytes(selected: List<Choice>): Long =
        selected.filter { it.installed }.sumOf { it.installedBytes.coerceAtLeast(0L) }

    /** Region ids still missing from a layer that is stored per region. */
    fun missingCoverage(requested: Set<String>, already: Set<String>): Set<String> =
        requested - already
}
