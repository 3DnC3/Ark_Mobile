package com.example.arkmobile.ai.resource

/**
 * Model profiles mapped to the chat tiers the app already downloads.
 * The existing 4B tier remains the baseline; no profile here downloads
 * anything automatically — selection is advisory until the user picks a
 * tier in the chat model card (existing manual selection stays in charge).
 */
data class ModelProfile(
    val id: String,
    val displayName: String,
    /** Chat tier filename, or null when no such tier is offered yet. */
    val fileName: String?,
    /** On-disk size of the quantized bundle (0 when not offered). */
    val sizeBytes: Long,
    val minRamBytes: Long,
    val contextTokens: Int,
)

object ModelSelectionManager {

    private const val GB = 1_000_000_000L

    val profiles: List<ModelProfile> = listOf(
        ModelProfile(
            id = "lightweight-0.6b",
            displayName = "Lightweight (0.6B)",
            fileName = "Qwen3-0.6B.litertlm",
            sizeBytes = 613_722_264L,
            minRamBytes = 3 * GB,
            contextTokens = 3072,
        ),
        ModelProfile(
            id = "standard-1.7b",
            displayName = "Standard (1.7B)",
            fileName = "Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
            sizeBytes = 977_184_032L,
            minRamBytes = 4 * GB,
            contextTokens = 3072,
        ),
        ModelProfile(
            id = "baseline-4b",
            displayName = "Baseline (4B)",
            fileName = "qwen3_4b_mixed_int4.litertlm",
            sizeBytes = 2_272_935_936L,
            minRamBytes = 6 * GB,
            contextTokens = 3072,
        ),
        ModelProfile(
            id = "advanced-8b",
            displayName = "Advanced (8B)",
            fileName = null,
            sizeBytes = 4_500_000_000L,
            minRamBytes = 10 * GB,
            contextTokens = 4096,
        ),
    )

    /**
     * Heuristic resident-memory estimate: quantized weights plus a KV-cache
     * allowance (~1.5 KB/token at these sizes) plus runtime overhead.
     * Deliberately conservative; the audit lists calibration as follow-up.
     */
    fun estimateResidentBytes(profile: ModelProfile, contextTokens: Int): Long {
        val weights = profile.sizeBytes
        val kvCache = contextTokens.coerceAtLeast(0).toLong() * 1_500L
        val overhead = 400_000_000L
        return weights + weights / 5 + kvCache + overhead
    }

    fun compatibility(
        snapshot: ResourceSnapshot,
        profile: ModelProfile,
        contextTokens: Int = profile.contextTokens,
    ): Compatibility {
        val reasons = mutableListOf<String>()
        if (profile.fileName == null) {
            reasons += "Not offered in the app yet"
            return Compatibility(false, reasons)
        }
        if (snapshot.totalRamBytes in 1 until profile.minRamBytes) {
            reasons += "Device RAM below this profile's minimum"
        }
        if (snapshot.lowMemory) reasons += "System reports low memory"
        val resident = estimateResidentBytes(profile, contextTokens)
        val budget = (snapshot.availableRamBytes * 55 / 100).coerceAtLeast(0L)
        if (resident > budget) {
            reasons += "Estimated resident memory exceeds 55% of currently available RAM"
        }
        if (snapshot.thermalStatus >= 3) {
            reasons += "Thermal state is severe or worse"
        }
        return Compatibility(reasons.isEmpty(), reasons)
    }

    /**
     * Best compatible profile: prefer installed tiers (largest first so the
     * baseline 4B wins when it fits), otherwise the largest compatible
     * downloadable profile, otherwise the lightest profile.
     */
    fun recommend(snapshot: ResourceSnapshot, installedFileNames: Set<String> = emptySet()): ModelProfile {
        val offered = profiles.filter { it.fileName != null }
        val compatible = offered.filter { compatibility(snapshot, it).compatible }
        if (compatible.isEmpty()) return offered.first()
        val installedCompatible = compatible.filter { it.fileName in installedFileNames }
        val pool = installedCompatible.ifEmpty { compatible }
        return pool.maxByOrNull { it.sizeBytes } ?: offered.first()
    }

    data class Compatibility(val compatible: Boolean, val reasons: List<String>)
}
