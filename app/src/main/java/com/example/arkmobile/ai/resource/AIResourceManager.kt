package com.example.arkmobile.ai.resource

import android.content.Context

/** Operating modes the workload scheduler can fall back through under pressure. */
enum class OperatingMode {
    PERFORMANCE,
    BALANCED,
    BATTERY_SAVER,
    LOW_MEMORY,
    EMERGENCY,
}

/** One point-in-time view of device resources (see DeviceCapabilityDetector). */
data class ResourceSnapshot(
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val lowMemory: Boolean,
    val appPssBytes: Long,
    val batteryPercent: Int,
    val charging: Boolean,
    val powerSaveMode: Boolean,
    /** PowerManager thermal status: 0 none … 3 severe, 4 critical, 5 emergency, 6 shutdown. */
    val thermalStatus: Int,
    val storageAvailableBytes: Long,
    val storageTotalBytes: Long,
    val abi: String,
    val sdkInt: Int,
    val cpuCores: Int,
    val glEsVersion: String,
) {
    val availableRamFraction: Double
        get() = if (totalRamBytes > 0L) {
            availableRamBytes.toDouble() / totalRamBytes.toDouble()
        } else {
            0.0
        }
}

/** Pure mode policy: snapshot in, operating mode + adjustments out. Unit-tested. */
object ResourcePolicy {

    /** Context token budget per mode, fed into the LLM engine config. */
    fun contextTokenBudget(mode: OperatingMode): Int = when (mode) {
        OperatingMode.PERFORMANCE, OperatingMode.BALANCED -> 3072
        OperatingMode.BATTERY_SAVER -> 2048
        OperatingMode.LOW_MEMORY -> 1536
        OperatingMode.EMERGENCY -> 1024
    }

    /** Retrieval passage budget per mode. */
    fun retrievalBatchSize(mode: OperatingMode): Int = when (mode) {
        OperatingMode.PERFORMANCE -> 20
        OperatingMode.BALANCED -> 12
        OperatingMode.BATTERY_SAVER -> 12
        OperatingMode.LOW_MEMORY -> 8
        OperatingMode.EMERGENCY -> 6
    }

    /** Background (deferrable) indexing pauses under memory/thermal pressure. */
    fun indexingAllowed(mode: OperatingMode): Boolean =
        mode != OperatingMode.LOW_MEMORY && mode != OperatingMode.EMERGENCY

    fun decide(snapshot: ResourceSnapshot): OperatingMode {
        val avail = snapshot.availableRamFraction
        val batteryKnown = snapshot.batteryPercent in 0..100
        val discharging = batteryKnown && !snapshot.charging
        return when {
            snapshot.lowMemory ||
                avail < 0.12 ||
                snapshot.thermalStatus >= 3 ||
                (discharging && snapshot.batteryPercent < 5) -> OperatingMode.EMERGENCY
            avail < 0.22 ||
                snapshot.thermalStatus >= 2 ||
                (discharging && snapshot.batteryPercent < 15) -> OperatingMode.LOW_MEMORY
            snapshot.powerSaveMode ||
                (discharging && snapshot.batteryPercent < 30) -> OperatingMode.BATTERY_SAVER
            avail >= 0.45 &&
                snapshot.thermalStatus <= 1 &&
                (!discharging || snapshot.batteryPercent >= 50) -> OperatingMode.PERFORMANCE
            else -> OperatingMode.BALANCED
        }
    }
}

/**
 * Entry point for resource-aware decisions. Stateless snapshot reads are
 * cheap (framework calls only); [ResourceMonitor] adds lifecycle polling
 * for screens that want a live feed.
 */
object AIResourceManager {

    // Reserve for the answer (MAX_OUTPUT_TOKENS in LocalAiManager), the
    // system instruction and the rolling chat history; ~4 chars per token.
    private const val OUTPUT_AND_HISTORY_RESERVE_TOKENS = 1536
    private const val MIN_PROMPT_TOKENS = 256
    private const val CHARS_PER_TOKEN = 4

    fun snapshot(context: Context): ResourceSnapshot =
        DeviceCapabilityDetector.snapshot(context.applicationContext)

    fun mode(context: Context): OperatingMode =
        ResourcePolicy.decide(snapshot(context))

    /** Gate for background work: user-initiated work always runs. */
    fun shouldIndexNow(context: Context, deferrable: Boolean): Boolean =
        !deferrable || ResourcePolicy.indexingAllowed(mode(context))

    fun contextTokenBudget(context: Context): Int =
        ResourcePolicy.contextTokenBudget(mode(context))

    /** Passage budget for one retrieval question under the current mode. */
    fun retrievalBatchSize(context: Context): Int =
        ResourcePolicy.retrievalBatchSize(mode(context))

    /**
     * Characters of retrieved context a prompt can afford: the context token
     * budget minus the output and chat-history reserve, at ~4 chars/token.
     * Keeps RAG assembly inside the KV window on low-memory modes.
     */
    fun retrievalPromptChars(context: Context): Int {
        val tokens = (contextTokenBudget(context) - OUTPUT_AND_HISTORY_RESERVE_TOKENS)
            .coerceAtLeast(MIN_PROMPT_TOKENS)
        return tokens * CHARS_PER_TOKEN
    }

    /** One-line human summary for diagnostics UIs. */
    fun summaryText(context: Context): String {
        val snapshot = snapshot(context)
        val mode = ResourcePolicy.decide(snapshot)
        val freeGb = snapshot.availableRamBytes / 1_000_000_000.0
        val profile = ModelSelectionManager.recommend(snapshot)
        return "${modeLabel(mode)} · ${"%.1f".format(freeGb)} GB free · ${profile.displayName} recommended"
    }

    fun modeLabel(mode: OperatingMode): String = when (mode) {
        OperatingMode.PERFORMANCE -> "Performance"
        OperatingMode.BALANCED -> "Balanced"
        OperatingMode.BATTERY_SAVER -> "Battery Saver"
        OperatingMode.LOW_MEMORY -> "Low Memory"
        OperatingMode.EMERGENCY -> "Emergency"
    }
}
