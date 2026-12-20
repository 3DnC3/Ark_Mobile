package com.example.arkmobile.synthesize

/**
 * Rules for the optional answer model. The published file is the ggml-org
 * Qwen3-1.7B Q4_K_M GGUF. A larger file is refused unless the high-RAM
 * switch is on and the phone has enough memory.
 */
internal object AnswerModelPolicy {
    const val URL =
        "https://huggingface.co/ggml-org/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf"
    const val SHA256 = "d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5"
    const val BYTES = 1_282_439_264L
    const val FILE_NAME = "Qwen3-1.7B-Q4_K_M.gguf"
    const val DIRECTORY = "models/qwen3-1.7b"
    const val CONTEXT = 4096
    const val MAX_TOKENS = 384
    const val MIN_RAM_BYTES = 6L * 1024 * 1024 * 1024
    const val LARGE_RAM_BYTES = 7L * 1024 * 1024 * 1024
    const val LARGE_MAX_BYTES = 3L * 1024 * 1024 * 1024

    fun copyCap(announced: Long, allowLarge: Boolean): Long? = when {
        announced < 0L -> if (allowLarge) LARGE_MAX_BYTES else BYTES
        announced > BYTES -> if (allowLarge && announced <= LARGE_MAX_BYTES) announced else null
        else -> announced
    }

    /**
     * Null means the file may be installed. [totalRam] of 0 means the size
     * could not be read, so only a larger file is refused.
     */
    fun refusal(
        length: Long,
        publishedMatch: Boolean,
        gguf: Boolean,
        allowLarge: Boolean,
        totalRam: Long,
    ): String? {
        if (publishedMatch) {
            if (totalRam in 1 until MIN_RAM_BYTES) {
                return "This phone does not have enough memory for the answer model. " +
                    "The installed model was left as it is."
            }
            return null
        }
        if (length > BYTES) {
            if (!allowLarge) {
                return "A larger answer model stays off. The installed model was left as it is."
            }
            if (totalRam < LARGE_RAM_BYTES) {
                return "A larger answer model needs a phone with at least 7 GiB of memory. " +
                    "The installed model was left as it is."
            }
            if (!gguf) {
                return "This file is not a GGUF model. The installed model was left as it is."
            }
            if (length > LARGE_MAX_BYTES) {
                return "That model is larger than 3 GB. The installed model was left as it is."
            }
            return null
        }
        return "The answer model checksum did not match. The installed model was left as it is."
    }
}
