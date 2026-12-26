package com.example.arkmobile.shared.library

internal data class ZimHit(
    val path: String,
    val title: String,
    val snippet: String,
)

internal object ZimSearch {
    private val ready: Boolean = runCatching { System.loadLibrary("ark_zim") }.isSuccess

    fun hits(path: String, query: String, limit: Int): List<ZimHit> {
        if (!ready || query.isBlank() || limit <= 0) return emptyList()
        val flat = runCatching { nativeSearch(path, query, limit.coerceAtMost(8)) }.getOrNull() ?: return emptyList()
        val out = ArrayList<ZimHit>(flat.size / 3)
        var index = 0
        while (index + 2 < flat.size) {
            out += ZimHit(flat[index], flat[index + 1], flat[index + 2])
            index += 3
        }
        return out
    }

    private external fun nativeSearch(path: String, query: String, limit: Int): Array<String>
}
