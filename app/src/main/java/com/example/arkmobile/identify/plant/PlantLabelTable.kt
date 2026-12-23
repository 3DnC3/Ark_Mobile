package com.example.arkmobile.identify.plant

import com.example.arkmobile.library.JsonLite
import java.io.File

/**
 * Reads the published labels.json object. Keys are decimal indices
 * "0".."14828" and values are Latin species names. Any other shape is
 * rejected so a checksum collision or a truncated rewrite cannot name a plant.
 */
internal object PlantLabelTable {

    fun read(file: File, expectedCount: Int): List<String>? {
        if (!file.isFile || expectedCount <= 0) return null
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        return parse(text, expectedCount)
    }

    fun parse(text: String, expectedCount: Int): List<String>? {
        if (expectedCount <= 0) return null
        val fields = runCatching { JsonLite.parse(text) as? Map<*, *> }.getOrNull() ?: return null
        if (fields.size != expectedCount) return null
        val names = arrayOfNulls<String>(expectedCount)
        for ((key, value) in fields) {
            val index = key?.toString()?.toIntOrNull() ?: return null
            if (index !in names.indices) return null
            val name = value as? String ?: return null
            if (name.isBlank() || names[index] != null) return null
            names[index] = name
        }
        if (names.any { it == null }) return null
        return names.map { it!! }
    }
}
