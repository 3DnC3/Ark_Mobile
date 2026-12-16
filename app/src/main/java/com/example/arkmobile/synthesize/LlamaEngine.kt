package com.example.arkmobile.synthesize

/**
 * JNI boundary for llama.cpp. The weights stay in app storage. This class
 * does not log the prompt or the answer.
 */
internal object LlamaEngine {
    private var libraryReady = false

    fun ensureLibrary(): String? {
        if (libraryReady) return null
        return try {
            System.loadLibrary("ark_llama")
            libraryReady = true
            null
        } catch (error: UnsatisfiedLinkError) {
            "The answer engine is not in this build."
        }
    }

    fun load(path: String, threads: Int): String? {
        val missing = ensureLibrary()
        if (missing != null) return missing
        val ok = nativeLoad(path, AnswerModelPolicy.CONTEXT, threads.coerceIn(1, 4))
        if (ok) return null
        val detail = nativeLastError()
        return detail.ifBlank { "The answer model could not be loaded." }
    }

    fun generate(prompt: String, maxTokens: Int): Pair<String, String?> {
        val text = nativeGenerate(prompt, maxTokens)
        val error = nativeLastError()
        return text to error.ifBlank { null }
    }

    fun unload() {
        if (libraryReady) nativeUnload()
    }

    fun lastTokens(): Int = if (libraryReady) nativeLastTokens() else 0

    private external fun nativeLoad(path: String, nCtx: Int, threads: Int): Boolean
    private external fun nativeGenerate(prompt: String, maxTokens: Int): String
    private external fun nativeUnload()
    private external fun nativeLastError(): String
    private external fun nativeLastTokens(): Int
}
