package com.example.arkmobile.storage

/**
 * Display sizes such as "26.7 MB" or "4.9 GB", using the same 1024-based
 * units as [com.example.arkmobile.library.LibraryDownloadService.formatBytes].
 * Returns 0 when the text has no size.
 *
 * These labels are rounded approximations. This object only provides a
 * conservative upper bound for storage prechecks; it intentionally has no
 * exact-byte conversion that could be mistaken for download metadata.
 */
object FileSizeLabels {
    private val pattern = Regex("""(\d+(?:\.\d+)?)\s*(B|KB|MB|GB|TB)\b""", RegexOption.IGNORE_CASE)

    /**
     * Conservative upper bound of the real size represented by a rounded label.
     * Used only for storage prechecks; never pass it as an exact download size.
     */
    fun upperBoundBytes(label: String): Long {
        val parsed = parse(label) ?: return 0L
        val valueText = parsed.valueText
        val decimals = valueText.substringAfter('.', "").length
        val halfStep = 0.5 * Math.pow(10.0, -decimals.toDouble())
        val bytes = (parsed.value + halfStep) * parsed.factor
        if (!bytes.isFinite() || bytes >= Long.MAX_VALUE) return Long.MAX_VALUE
        return kotlin.math.ceil(bytes).toLong()
    }

    private data class Parsed(val value: Double, val valueText: String, val factor: Double)

    private fun parse(label: String): Parsed? {
        val match = pattern.find(label) ?: return null
        val valueText = match.groupValues[1]
        val value = valueText.toDoubleOrNull() ?: return null
        if (value <= 0.0) return null
        val factor = when (match.groupValues[2].uppercase()) {
            "B" -> 1.0
            "KB" -> 1024.0
            "MB" -> 1024.0 * 1024.0
            "GB" -> 1024.0 * 1024.0 * 1024.0
            "TB" -> 1024.0 * 1024.0 * 1024.0 * 1024.0
            else -> return null
        }
        return Parsed(value, valueText, factor)
    }
}
