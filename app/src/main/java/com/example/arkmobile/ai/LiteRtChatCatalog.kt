package com.example.arkmobile.ai

import java.util.Locale

/**
 * LiteRT-LM chat models the status menu can download.
 *
 * Sizes and SHA-256 values are the Hugging Face LFS objects at the pinned
 * commits. The SHA-256 is the LFS oid, which is the file hash. Working-RAM
 * figures are estimates of weights, runtime, KV cache, and a vision encoder
 * where the model has one. They are not the download size.
 *
 * Only Qwen3 0.6B is a model this app has loaded and used for chat. The other
 * entries are published LiteRT-LM files. They stay unverified until a phone
 * loads that file and returns a reply.
 */
object LiteRtChatCatalog {

    const val GIB: Long = 1024L * 1024L * 1024L

    /** Half a GiB. A phone sold as 8 GB often reports about 7.5 GiB. */
    private const val TIER_SLACK_BYTES: Long = GIB / 2L

    data class Model(
        val id: String,
        val displayName: String,
        val fileName: String,
        val downloadUrl: String,
        val exactBytes: Long,
        /** Empty when no published checksum is pinned. */
        val sha256: String,
        val acceptsImages: Boolean,
        /** Practical context cap. The engine uses the smaller of this and the device budget. */
        val contextTokens: Int,
        val maxOutputTokens: Int,
        val experimental: Boolean,
        /** Optional vision model. Never the automatic recommendation. */
        val specialist: Boolean,
        val chatTemplate: String,
        /** Free RAM that can load this model without a warning. */
        val comfortableFreeRamBytes: Long,
        /** Free RAM below this is likely to crash the process, so loading stops. */
        val minimumFreeRamBytes: Long,
        val runtimeNote: String,
    )

    private fun gib(whole: Int, extraTenths: Int = 0): Long =
        whole * GIB + (extraTenths * GIB) / 10L

    val models: List<Model> = listOf(
        Model(
            id = "qwen3-0.6b",
            displayName = "Qwen3 0.6B",
            fileName = "Qwen3-0.6B.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/" +
                "8d42ab5f1db14cad987fac57aeb17d070f9e180d/Qwen3-0.6B.litertlm",
            exactBytes = 613_722_264L,
            sha256 = "",
            acceptsImages = false,
            contextTokens = 3072,
            maxOutputTokens = 1024,
            experimental = false,
            specialist = false,
            chatTemplate = "qwen3",
            comfortableFreeRamBytes = gib(2),
            minimumFreeRamBytes = gib(1),
            runtimeNote = "litertlm-android 0.21.0 CPU. This file has been used for chat on 0.18.1.",
        ),
        Model(
            id = "gemma-4-e2b",
            displayName = "Gemma 4 E2B",
            fileName = "gemma-4-E2B-it.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/" +
                "c6a1202a829ddd234650c1adaebfa7215c935c8b/gemma-4-E2B-it.litertlm",
            exactBytes = 2_481_831_936L,
            sha256 = "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415",
            acceptsImages = true,
            contextTokens = 4096,
            maxOutputTokens = 1024,
            experimental = false,
            specialist = false,
            chatTemplate = "gemma4",
            comfortableFreeRamBytes = gib(4),
            minimumFreeRamBytes = gib(2, 5),
            runtimeNote = "litertlm-android 0.21.0 CPU file. The published file stores weights in " +
                "TFLiteWeights sections, which 0.18.1 cannot open. Not load-tested on 0.21.0 in this app. " +
                "Identify keeps its own copy of an older Gemma file and does not use this one.",
        ),
        Model(
            id = "gemma-4-e4b",
            displayName = "Gemma 4 E4B",
            fileName = "gemma-4-E4B-it.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/" +
                "b36a48015f01c40eb6f973fc4dd3b7e67d1f734e/gemma-4-E4B-it.litertlm",
            exactBytes = 3_486_040_064L,
            sha256 = "5fe10535721076d52470ace26f54952b1648fbbaf5e56f707e5432a74dc5bd1d",
            acceptsImages = true,
            contextTokens = 4096,
            maxOutputTokens = 1024,
            experimental = false,
            specialist = false,
            chatTemplate = "gemma4",
            comfortableFreeRamBytes = gib(5, 5),
            minimumFreeRamBytes = gib(3, 5),
            runtimeNote = "litertlm-android 0.21.0 CPU file. The published file stores weights in " +
                "TFLiteWeights sections, which 0.18.1 cannot open. Not load-tested on 0.21.0 in this app.",
        ),
        Model(
            id = "qwen2-vl-2b",
            displayName = "Qwen2-VL-2B",
            fileName = "Qwen2-VL-2B.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Qwen2-VL-2B/resolve/" +
                "d42b67c2126a94a97f5f34c9667da4aa20f11f14/Qwen2-VL-2B.litertlm",
            exactBytes = 1_783_808_000L,
            sha256 = "5b0fa0cf7bd30f22c13ab78f1a73689ece9c93d0fc0384c248dc4f0e28e67ca6",
            acceptsImages = true,
            contextTokens = 4096,
            maxOutputTokens = 1024,
            experimental = true,
            specialist = true,
            chatTemplate = "qwen2-vl",
            comfortableFreeRamBytes = gib(3, 5),
            minimumFreeRamBytes = gib(2, 2),
            runtimeNote = "Shared vision companion for every chat model. " +
                "litertlm-android 0.21.0 accepts visionBackend and one image. " +
                "This file is not load-tested in this app.",
        ),
        Model(
            id = "qwen3-8b-int4",
            displayName = "Qwen3-8B INT4",
            fileName = "qwen3_8b_mixed_int4.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-8B/resolve/" +
                "0c83ba17db1e6dab41d400da0f3bd8e86a690e81/qwen3_8b_mixed_int4.litertlm",
            exactBytes = 4_887_412_736L,
            sha256 = "cb4e6d0de4bbf6656d177812cf0c6a983967dedd17e7f88e84b901c3a9862a42",
            acceptsImages = false,
            contextTokens = 8192,
            maxOutputTokens = 1024,
            experimental = true,
            specialist = false,
            chatTemplate = "qwen3",
            comfortableFreeRamBytes = gib(7),
            minimumFreeRamBytes = gib(5),
            runtimeNote = "Experimental text-only file. Enough RAM does not mean this runtime can load it.",
        ),
        Model(
            id = "qwen3-8b-int8",
            displayName = "Qwen3-8B INT8",
            fileName = "qwen3_8b_channelwise_int8_float32kv.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-8B/resolve/" +
                "0c83ba17db1e6dab41d400da0f3bd8e86a690e81/qwen3_8b_channelwise_int8_float32kv.litertlm",
            exactBytes = 8_307_720_192L,
            sha256 = "2c24953f2ade203216d6588376dbabcecdd0aebac11667d4c24f1819e418e82c",
            acceptsImages = false,
            contextTokens = 8192,
            maxOutputTokens = 1024,
            experimental = true,
            specialist = false,
            chatTemplate = "qwen3",
            comfortableFreeRamBytes = gib(11),
            minimumFreeRamBytes = gib(8, 5),
            runtimeNote = "Experimental text-only file with a float KV cache. Not load-tested in this app.",
        ),
    )

    /** The chat file Identify still downloads beside the plant identifier. */
    val defaultModel: Model = models.first { it.id == "qwen3-0.6b" }

    /** Qwen2-VL. One shared file, not a primary chat model. */
    fun visionModel(): Model = byId("qwen2-vl-2b")

    fun primaryModels(): List<Model> = models.filter { !it.specialist }

    enum class VisionCompatibility { EXPERIMENTAL, RECOMMENDED }

    /**
     * 8 GB and above is the recommended range. 6 GB and anything smaller stays
     * experimental so the user can try it with a warning.
     */
    fun visionCompatibility(totalRamBytes: Long): VisionCompatibility =
        if (ramTierGb(totalRamBytes) >= 8) {
            VisionCompatibility.RECOMMENDED
        } else {
            VisionCompatibility.EXPERIMENTAL
        }

    fun byId(id: String): Model = models.first { it.id == id }

    fun byFileName(fileName: String): Model? = models.firstOrNull { it.fileName == fileName }

    /**
     * 6, 8, 12, 16, or 24. Values between those land on the next lower tier.
     * Unknown or tiny RAM returns 0, which recommends Qwen3 0.6B.
     */
    fun ramTierGb(totalRamBytes: Long): Int {
        if (totalRamBytes <= 0L) return 0
        var tier = 0
        for (candidate in intArrayOf(6, 8, 12, 16, 24)) {
            val floor = candidate * GIB - TIER_SLACK_BYTES
            if (totalRamBytes >= floor) tier = candidate else break
        }
        return tier
    }

    fun preferredForTier(tierGb: Int): Model = when (tierGb) {
        6 -> byId("gemma-4-e2b")
        8, 12 -> byId("gemma-4-e4b")
        16 -> byId("qwen3-8b-int4")
        24 -> byId("qwen3-8b-int8")
        else -> defaultModel
    }

    /** Primary that matches this phone's total RAM. Free RAM does not change it. */
    fun bestFit(totalRamBytes: Long): Model = preferredForTier(ramTierGb(totalRamBytes))

    /**
     * Largest primary that is comfortable in the free RAM. Total RAM picks the
     * starting tier, then free RAM and the low-memory flag can move the result
     * down. The status badge uses [bestFit] so it stays on the phone's tier.
     * The vision specialist is never chosen here.
     */
    fun recommend(totalRamBytes: Long, availableRamBytes: Long, lowMemory: Boolean): Model {
        if (lowMemory) return defaultModel
        val preferred = preferredForTier(ramTierGb(totalRamBytes))
        if (availableRamBytes <= 0L || availableRamBytes >= preferred.comfortableFreeRamBytes) {
            return preferred
        }
        return models
            .filter { model ->
                !model.specialist && availableRamBytes >= model.comfortableFreeRamBytes
            }
            .maxByOrNull { it.comfortableFreeRamBytes }
            ?: defaultModel
    }

    /**
     * Non-null when loading should be refused. Unknown free RAM (0) does not
     * invent a block. A system low-memory flag blocks anything above the
     * comfortable line, including a model that is still above the crash floor.
     */
    fun blockReason(model: Model, availableRamBytes: Long, lowMemory: Boolean): String? {
        if (availableRamBytes <= 0L) return null
        val belowFloor = availableRamBytes < model.minimumFreeRamBytes
        val pressure = lowMemory && availableRamBytes < model.comfortableFreeRamBytes
        if (!belowFloor && !pressure) return null
        return "${model.displayName} needs about ${sizeLabel(model.comfortableFreeRamBytes)} free to load. " +
            "This phone has ${sizeLabel(availableRamBytes)} free, so loading was stopped to avoid a crash."
    }

    /** Non-null when the user may still load, with a warning. */
    fun memoryWarning(model: Model, availableRamBytes: Long, lowMemory: Boolean): String? {
        if (blockReason(model, availableRamBytes, lowMemory) != null) return null
        if (availableRamBytes <= 0L || availableRamBytes >= model.comfortableFreeRamBytes) return null
        return "${model.displayName} is more comfortable with ${sizeLabel(model.comfortableFreeRamBytes)} free. " +
            "This phone has ${sizeLabel(availableRamBytes)} free."
    }

    fun sizeLabel(bytes: Long): String {
        if (bytes >= 1_000_000_000L) {
            return String.format(Locale.US, "%.2f GB", bytes / 1_000_000_000.0)
        }
        val mb = (bytes + 500_000L) / 1_000_000L
        return "$mb MB"
    }

    fun inputLabel(model: Model): String = if (model.acceptsImages) "Text + Images" else "Text only"
}
