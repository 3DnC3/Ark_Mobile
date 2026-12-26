package com.example.arkmobile.shared

import android.os.Handler
import android.os.Looper

internal object LlamaChat {
    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var tokenSink: ((String) -> Unit)? = null
    private var libraryReady = false

    private fun ensureLibrary(): String? {
        if (libraryReady) return null
        return try {
            System.loadLibrary("ark_llama_chat")
            libraryReady = true
            null
        } catch (_: UnsatisfiedLinkError) {
            "The answer engine is not in this build."
        }
    }

    @Synchronized
    fun load(path: String, contextTokens: Int, threads: Int): String? {
        ensureLibrary()?.let { return it }
        return try {
            val ok = nativeLoad(path, contextTokens, threads)
            if (ok) null else nativeLastError().ifBlank { "The answer model could not be loaded." }
        } catch (_: OutOfMemoryError) {
            nativeUnload()
            "This model does not fit in memory."
        }
    }

    @Synchronized
    fun stream(user: String, fallback: String, maxTokens: Int, onToken: (String) -> Unit): String? {
        val missing = ensureLibrary()
        if (missing != null) return missing
        tokenSink = onToken
        return try {
            nativeStream(user, fallback, maxTokens).ifBlank { null }
        } catch (_: OutOfMemoryError) {
            nativeUnload()
            "This model does not fit in memory."
        } finally {
            tokenSink = null
        }
    }

    fun cancel() {
        if (libraryReady) nativeCancel()
    }

    @Synchronized
    fun unload() {
        if (libraryReady) nativeUnload()
    }

    @JvmStatic
    fun onNativeToken(piece: String) {
        val sink = tokenSink ?: return
        handler.post { sink.invoke(piece) }
    }

    @JvmStatic
    private external fun nativeLoad(path: String, nCtx: Int, threads: Int): Boolean

    @JvmStatic
    private external fun nativeStream(user: String, fallback: String, maxTokens: Int): String

    @JvmStatic
    private external fun nativeCancel()

    @JvmStatic
    private external fun nativeUnload()

    @JvmStatic
    private external fun nativeLastError(): String
}
