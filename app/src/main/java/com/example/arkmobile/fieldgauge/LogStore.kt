package com.example.arkmobile.fieldgauge

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

data class LogEntry(
    val time: Long, val label: String, val mode: String,
    val values: String, val notes: String, val photo: String?
)

class LogStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("fieldgauge_log", Context.MODE_PRIVATE)
    val entries = mutableStateListOf<LogEntry>().apply { addAll(load()) }

    private fun load(): List<LogEntry> = runCatching {
        val a = JSONArray(prefs.getString("e", "[]"))
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            LogEntry(o.getLong("t"), o.getString("l"), o.getString("m"),
                o.getString("v"), o.getString("n"), o.optString("p").ifBlank { null })
        }
    }.getOrDefault(emptyList())

    private fun persist() {
        val a = JSONArray()
        entries.forEach {
            a.put(JSONObject().put("t", it.time).put("l", it.label).put("m", it.mode)
                .put("v", it.values).put("n", it.notes).put("p", it.photo ?: ""))
        }
        prefs.edit { putString("e", a.toString()) }
    }

    fun add(e: LogEntry) { entries.add(0, e); persist() }
    fun remove(e: LogEntry) { entries.remove(e); persist() }

    fun csv(): String = buildString {
        fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
        appendLine("date,label,mode,values,notes,photo")
        entries.forEach {
            appendLine(listOf(DateFormat.getDateTimeInstance().format(Date(it.time)),
                it.label, it.mode, it.values, it.notes, it.photo ?: "").joinToString(",") { v -> q(v) })
        }
    }
}
