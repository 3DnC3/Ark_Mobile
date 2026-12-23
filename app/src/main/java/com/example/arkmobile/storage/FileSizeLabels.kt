package com.example.arkmobile.storage

/**
 * Display sizes such as "26.7 MB" or "4.9 GB", using the same 1024-based
 * units as [com.example.arkmobile.library.LibraryDownloadService.formatBytes].
 * Returns 0 when the text has no size.
 */
object FileSizeLabels {
    private val pattern = Regex("""(\d+(?:\.\d+)?)\s*(B|KB|MB|GB|TB)\b""", RegexOption.IGNORE_CASE)

    fun bytes(label: String): Long {
        val match = pattern.find(label) ?: return 0L
        val value = match.groupValues[1].toDoubleOrNull() ?: return 0L
        if (value <= 0.0) return 0L
        val factor = when (match.groupValues[2].uppercase()) {
            "B" -> 1.0
            "KB" -> 1024.0
            "MB" -> 1024.0 * 1024.0
            "GB" -> 1024.0 * 1024.0 * 1024.0
            "TB" -> 1024.0 * 1024.0 * 1024.0 * 1024.0
            else -> return 0L
        }
        val bytes = value * factor
        if (bytes >= Long.MAX_VALUE) return Long.MAX_VALUE
        return bytes.toLong()
    }
}
