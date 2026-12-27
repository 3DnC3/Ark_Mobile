package com.example.arkmobile.shared.model

private const val MB = 1024L * 1024L
private const val GB = 1024L * MB

const val DOWNLOAD_HEADROOM_BYTES = 256L * MB

enum class ModelFamily { Qwen, Gemma }

data class CatalogModel(
    val id: String,
    val name: String,
    val fileName: String,
    val bytes: Long,
    val minRamBytes: Long,
    val context: Int,
    val sha256: String,
    val url: String,
    val family: ModelFamily,
)

object ModelCatalog {
    val entries: List<CatalogModel> = listOf(
        CatalogModel(
            id = "qwen3.5-0.8b",
            name = "Qwen3.5 0.8B Q4_K_M",
            fileName = "Qwen3.5-0.8B-Q4_K_M.gguf",
            bytes = 532_517_120L,
            minRamBytes = 3L * GB,
            context = 4096,
            sha256 = "bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517",
            url = "https://huggingface.co/unsloth/Qwen3.5-0.8B-GGUF/resolve/6ab461498e2023f6e3c1baea90a8f0fe38ab64d0/Qwen3.5-0.8B-Q4_K_M.gguf",
            family = ModelFamily.Qwen,
        ),
        CatalogModel(
            id = "qwen3.5-2b",
            name = "Qwen3.5 2B Q4_K_M",
            fileName = "Qwen3.5-2B-Q4_K_M.gguf",
            bytes = 1_280_835_840L,
            minRamBytes = 4L * GB,
            context = 4096,
            sha256 = "aaf42c8b7c3cab2bf3d69c355048d4a0ee9973d48f16c731c0520ee914699223",
            url = "https://huggingface.co/unsloth/Qwen3.5-2B-GGUF/resolve/f6d5376be1edb4d416d56da11e5397a961aca8ae/Qwen3.5-2B-Q4_K_M.gguf",
            family = ModelFamily.Qwen,
        ),
        CatalogModel(
            id = "qwen3.5-4b",
            name = "Qwen3.5 4B Q4_K_M",
            fileName = "Qwen3.5-4B-Q4_K_M.gguf",
            bytes = 2_740_937_888L,
            minRamBytes = 7L * GB,
            context = 6144,
            sha256 = "00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4",
            url = "https://huggingface.co/unsloth/Qwen3.5-4B-GGUF/resolve/e87f176479d0855a907a41277aca2f8ee7a09523/Qwen3.5-4B-Q4_K_M.gguf",
            family = ModelFamily.Qwen,
        ),
        CatalogModel(
            id = "gemma4-e2b",
            name = "Gemma 4 E2B Q4_K_M",
            fileName = "gemma-4-E2B-it-Q4_K_M.gguf",
            bytes = 3_106_738_272L,
            minRamBytes = 8L * GB,
            context = 6144,
            sha256 = "740185b21d22ceb83a11c3aa62ad5842ef32c70f6096d756bbee85a1e4ec34b8",
            url = "https://huggingface.co/unsloth/gemma-4-E2B-it-GGUF/resolve/0314792d7f1f7e229411f620751375812bb9faf2/gemma-4-E2B-it-Q4_K_M.gguf",
            family = ModelFamily.Gemma,
        ),
    )

    fun byId(id: String): CatalogModel? = entries.firstOrNull { it.id == id }
}

fun recommendModel(totalRamBytes: Long?): CatalogModel? {
    val qwen = ModelCatalog.entries.filter { it.family == ModelFamily.Qwen }
    if (totalRamBytes == null || totalRamBytes <= 0L) {
        return qwen.first { it.id == "qwen3.5-2b" }
    }
    return qwen.filter { it.minRamBytes <= totalRamBytes }.maxByOrNull { it.minRamBytes }
}

fun nextSmallerQwen(failedId: String): CatalogModel? {
    val qwen = ModelCatalog.entries.filter { it.family == ModelFamily.Qwen }.sortedBy { it.minRamBytes }
    val index = qwen.indexOfFirst { it.id == failedId }
    if (index <= 0) return null
    return qwen[index - 1]
}

fun downloadAllowed(freeBytes: Long, model: CatalogModel): Boolean =
    freeBytes >= model.bytes + DOWNLOAD_HEADROOM_BYTES

fun rangeStart(partialBytes: Long): Long = partialBytes.coerceAtLeast(0L)

fun sha256Matches(actualHex: String, expectedHex: String): Boolean =
    actualHex.equals(expectedHex, ignoreCase = true)

enum class WeightStage { Absent, Partial, Ready }

data class WeightFiles(val readyBytes: Long, val partialBytes: Long)

fun weightStage(files: WeightFiles): WeightStage = when {
    files.readyBytes > 0L -> WeightStage.Ready
    files.partialBytes > 0L -> WeightStage.Partial
    else -> WeightStage.Absent
}

fun formatChatPrompt(family: ModelFamily, userText: String): String {
    val text = userText.trim()
    return when (family) {
        ModelFamily.Qwen -> "<|im_start|>user\n$text<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n"
        ModelFamily.Gemma -> "<bos><|turn>user\n$text<turn|>\n<|turn>model\n"
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes >= GB) {
        val tenths = (bytes * 10L + GB / 2) / GB
        val whole = tenths / 10
        val fraction = tenths % 10
        return "$whole.$fraction GB"
    }
    return "${bytes / MB} MB"
}
