package com.example.arkmobile.diagnose

import android.content.Context
import android.os.Debug
import com.example.arkmobile.BuildConfig
import com.example.arkmobile.library.JsonLite
import com.example.arkmobile.pack.PackSearcher
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * Writes the diagnostic file only while the debug build (or an explicit
 * release opt-in) and the settings switch are both on.
 */
internal object SurvivalDiagnosticsStore {
    private const val PREFS = "ark_mobile_prefs"
    private const val MAX_LINES = 200
    private val gate = Any()

    fun isEnabled(context: Context): Boolean = SurvivalDiagnostics.isEnabled(
        compiledIn = BuildConfig.SURVIVAL_DIAGNOSTICS,
        preference = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(SurvivalDiagnostics.PREF_KEY, false),
    )

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(SurvivalDiagnostics.PREF_KEY, enabled)
            .commit()
        if (enabled && BuildConfig.SURVIVAL_DIAGNOSTICS) noteProcess(context)
    }

    fun noteProcess(context: Context) {
        if (!isEnabled(context)) return
        val folder = folder(context) ?: return
        val marker = File(folder, "open")
        val unclean = marker.isFile
        writeAtom(marker, "1")
        record(
            context,
            "resume",
            mapOf(
                "unclean" to if (unclean) "true" else "false",
                "session" to System.currentTimeMillis().toString(),
            ),
        )
    }

    fun record(context: Context, kind: String, fields: Map<String, String>) {
        if (!isEnabled(context)) return
        val line = SurvivalDiagnostics.event(kind, fields) ?: return
        val folder = folder(context) ?: return
        synchronized(gate) {
            val log = File(folder, "survival.log")
            val prior = if (log.isFile) log.readLines() else emptyList()
            val kept = (prior + line).takeLast(MAX_LINES)
            writeAtom(log, kept.joinToString("\n", postfix = "\n"))
        }
    }

    fun pssKb(): String = Debug.getPss().coerceAtLeast(0).toString()

    fun export(context: Context): String {
        if (!BuildConfig.SURVIVAL_DIAGNOSTICS) return "Diagnostics are not in this build."
        val folder = folder(context) ?: return "App storage is not available."
        val log = File(folder, "survival.log")
        val events = if (log.isFile) log.readLines().filter { it.isNotBlank() } else emptyList()
        val out = File(folder, "survival-export.txt")
        writeAtom(out, SurvivalDiagnostics.exportText(events))
        return out.absolutePath
    }

    fun recordRecall(context: Context): String {
        if (!isEnabled(context)) return "Diagnostics are off."
        val folder = folder(context) ?: return "App storage is not available."
        val queries = File(folder, "queries.json")
        if (!queries.isFile) return "The queries file is not in diagnostics/queries.json."
        val labeled = runCatching { parseQueries(queries.readText()) }.getOrNull()
            ?: return "The queries file could not be read."
        if (labeled.isEmpty()) return "The queries file has no critical or general bucket."
        val buckets = RetrievalScore.byBucket(labeled) { text ->
            PackSearcher.search(context, text, limit = 8).passages.map { it.chunkId }
        }
        for (bucket in buckets) {
            record(
                context,
                "recall",
                mapOf(
                    "bucket" to bucket.name,
                    "count" to bucket.count.toString(),
                    "recall" to String.format(Locale.US, "%.3f", bucket.mean),
                ),
            )
        }
        return "Recorded ${buckets.size} retrieval buckets."
    }

    private fun parseQueries(text: String): List<RetrievalScore.Labeled> {
        val root = JsonLite.parse(text) as? Map<*, *> ?: return emptyList()
        val queries = root["queries"] as? List<*> ?: return emptyList()
        val labeled = mutableListOf<RetrievalScore.Labeled>()
        for (item in queries) {
            val map = item as? Map<*, *> ?: continue
            val bucket = map["bucket"] as? String ?: continue
            val query = map["text"] as? String ?: continue
            val ids = map["relevantChunkIds"] as? List<*> ?: continue
            val relevant = ids.mapNotNull { (it as? Number)?.toLong() }
            if (relevant.isEmpty()) continue
            labeled += RetrievalScore.Labeled(bucket, relevant, query)
        }
        return labeled
    }

    private fun folder(context: Context): File? {
        val root = context.getExternalFilesDir(null) ?: return null
        val folder = File(root, "diagnostics")
        folder.mkdirs()
        return folder
    }

    private fun writeAtom(file: File, text: String) {
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { output ->
            output.write(text.toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
    }
}
