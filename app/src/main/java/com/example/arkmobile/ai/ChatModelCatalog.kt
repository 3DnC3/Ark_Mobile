package com.example.arkmobile.ai

import kotlin.math.round

/**
 * Downloadable chat models pinned to the same Unsloth GGUF revisions
 * nomad-pocket offers: Qwen3.5 0.8B, 2B, and 4B, plus Gemma 4 E2B, all Q4_K_M.
 * Sizes and checksums are the Hugging Face LFS objects at those commits.
 */
enum class ChatModelFamily { Qwen, Gemma }

data class ChatModelChoice(
    val id: String,
    val name: String,
    val fileName: String,
    val bytes: Long,
    val minRamGb: Int,
    val contextTokens: Int,
    val sha256: String,
    val url: String,
    val family: ChatModelFamily,
)

object ChatModelCatalog {
    val models: List<ChatModelChoice> = listOf(
        ChatModelChoice(
            id = "qwen3.5-0.8b",
            name = "Qwen3.5 0.8B",
            fileName = "Qwen3.5-0.8B-Q4_K_M.gguf",
            bytes = 532_517_120L,
            minRamGb = 3,
            contextTokens = 4096,
            sha256 = "bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517",
            url = "https://huggingface.co/unsloth/Qwen3.5-0.8B-GGUF/resolve/6ab461498e2023f6e3c1baea90a8f0fe38ab64d0/Qwen3.5-0.8B-Q4_K_M.gguf",
            family = ChatModelFamily.Qwen,
        ),
        ChatModelChoice(
            id = "qwen3.5-2b",
            name = "Qwen3.5 2B",
            fileName = "Qwen3.5-2B-Q4_K_M.gguf",
            bytes = 1_280_835_840L,
            minRamGb = 4,
            contextTokens = 4096,
            sha256 = "aaf42c8b7c3cab2bf3d69c355048d4a0ee9973d48f16c731c0520ee914699223",
            url = "https://huggingface.co/unsloth/Qwen3.5-2B-GGUF/resolve/f6d5376be1edb4d416d56da11e5397a961aca8ae/Qwen3.5-2B-Q4_K_M.gguf",
            family = ChatModelFamily.Qwen,
        ),
        ChatModelChoice(
            id = "qwen3.5-4b",
            name = "Qwen3.5 4B",
            fileName = "Qwen3.5-4B-Q4_K_M.gguf",
            bytes = 2_740_937_888L,
            minRamGb = 7,
            contextTokens = 6144,
            sha256 = "00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4",
            url = "https://huggingface.co/unsloth/Qwen3.5-4B-GGUF/resolve/e87f176479d0855a907a41277aca2f8ee7a09523/Qwen3.5-4B-Q4_K_M.gguf",
            family = ChatModelFamily.Qwen,
        ),
        ChatModelChoice(
            id = "gemma4-e2b",
            name = "Gemma 4 E2B",
            fileName = "gemma-4-E2B-it-Q4_K_M.gguf",
            bytes = 3_106_738_272L,
            minRamGb = 8,
            contextTokens = 6144,
            sha256 = "740185b21d22ceb83a11c3aa62ad5842ef32c70f6096d756bbee85a1e4ec34b8",
            url = "https://huggingface.co/unsloth/gemma-4-E2B-it-GGUF/resolve/0314792d7f1f7e229411f620751375812bb9faf2/gemma-4-E2B-it-Q4_K_M.gguf",
            family = ChatModelFamily.Gemma,
        ),
    )

    fun byFileName(fileName: String): ChatModelChoice? = models.firstOrNull { it.fileName == fileName }

    /**
     * Largest Qwen that fits comfortably. Unknown RAM uses the 2B model.
     * A phone that reports about half a gigabyte under the marketed size still counts.
     */
    fun recommend(totalRamBytes: Long?): ChatModelChoice {
        val qwen = models.filter { it.family == ChatModelFamily.Qwen }
        if (totalRamBytes == null || totalRamBytes <= 0L) {
            return qwen.first { it.id == "qwen3.5-2b" }
        }
        val ram = marketedRamGb(totalRamBytes)
        return qwen.lastOrNull { comfortable(it, ram) } ?: qwen.first()
    }

    fun wrapPrompt(model: ChatModelChoice, userText: String): String {
        val text = userText.trim()
        return when (model.family) {
            ChatModelFamily.Qwen ->
                "<|im_start|>user\n$text<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n"
            ChatModelFamily.Gemma ->
                "<bos><|turn>user\n$text<turn|>\n<|turn>model\n"
        }
    }

    fun formatBytes(bytes: Long): String {
        val gb = 1024L * 1024L * 1024L
        val mb = 1024L * 1024L
        if (bytes >= gb) {
            val tenths = (bytes * 10L + gb / 2) / gb
            return "${tenths / 10}.${tenths % 10} GB"
        }
        return "${(bytes + mb / 2) / mb} MB"
    }

    private fun marketedRamGb(totalRamBytes: Long): Double {
        val gib = totalRamBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        return round(gib * 2.0) / 2.0
    }

    private fun comfortable(model: ChatModelChoice, ramGb: Double): Boolean {
        if (ramGb + 0.5 < model.minRamGb) return false
        return ramGb >= model.minRamGb + 0.5
    }
}
