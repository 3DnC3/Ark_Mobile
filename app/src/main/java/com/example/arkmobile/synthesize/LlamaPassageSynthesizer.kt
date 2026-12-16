package com.example.arkmobile.synthesize

import android.app.ActivityManager
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.example.arkmobile.pack.PackPassage

/**
 * Loads the answer model only for a button press, then drops it after two
 * minutes or under memory pressure. Passages are already on screen.
 */
internal object LlamaPassageSynthesizer {
    private const val TAG = "PassageSynthesizer"
    private const val IDLE_MS = 120_000L
    private val gate = Any()
    private val handler = Handler(Looper.getMainLooper())
    private val idle = Runnable { unload("inactivity") }
    private var registered = false

    fun register(app: Application) {
        if (registered) return
        registered = true
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) unload("trim")
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit

            override fun onLowMemory() {
                unload("low")
            }
        })
    }

    fun answer(context: Context, query: String, passages: List<PackPassage>): Synthesis {
        if (passages.isEmpty()) {
            return Synthesis(SynthesisPrompt.NOT_FOUND, "", "")
        }
        val root = context.getExternalFilesDir(null)
            ?: return Synthesis("", "", "App storage is not available.")
        if (!AnswerModelFiles.isActive(root)) {
            return Synthesis("", "", "The answer model is not installed. The passages above are unchanged.")
        }
        val file = AnswerModelFiles.finalFile(root)
        val published = file.length() == AnswerModelPolicy.BYTES
        val blocked = AnswerModelPolicy.refusal(
            length = file.length(),
            publishedMatch = published,
            gguf = true,
            allowLarge = AnswerModelPrefs.allowLarge(context),
            totalRam = totalRam(context),
        )
        if (blocked != null) return Synthesis("", "", blocked)
        synchronized(gate) {
            val started = SystemClock.elapsedRealtime()
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
            val loaded = LlamaEngine.load(file.absolutePath, threads)
            if (loaded != null) {
                Log.w(TAG, "load failed ms=${SystemClock.elapsedRealtime() - started}")
                return Synthesis("", "", loaded)
            }
            Log.i(TAG, "load ok bytes=${file.length()} threads=$threads ms=${SystemClock.elapsedRealtime() - started}")
            val prompt = SynthesisPrompt.build(query, passages)
            val generatedAt = SystemClock.elapsedRealtime()
            val (text, error) = LlamaEngine.generate(prompt, AnswerModelPolicy.MAX_TOKENS)
            val tokens = LlamaEngine.lastTokens()
            Log.i(
                TAG,
                "generate tokens=$tokens ms=${SystemClock.elapsedRealtime() - generatedAt} failed=${error != null}",
            )
            touchIdle()
            if (error != null && text.isBlank()) return Synthesis("", "", error)
            val (answer, unverified) = SynthesisPrompt.parse(text)
            val shown = answer.ifBlank { SynthesisPrompt.NOT_FOUND }
            return Synthesis(shown, unverified, "")
        }
    }

    fun unload(reason: String) {
        synchronized(gate) {
            handler.removeCallbacks(idle)
            LlamaEngine.unload()
            Log.i(TAG, "unload reason=$reason")
        }
    }

    private fun touchIdle() {
        handler.post {
            handler.removeCallbacks(idle)
            handler.postDelayed(idle, IDLE_MS)
        }
    }

    private fun totalRam(context: Context): Long {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return 0L
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return info.totalMem
    }
}
