package com.example.arkmobile.identify

import java.io.File

/**
 * Deletes a capture that was not accepted. A non-empty file that was accepted
 * is kept for Identify history. Files outside the app identify directory are
 * left alone.
 */
internal fun deleteUnusableCapture(path: String?, filesDir: File, accepted: Boolean) {
    if (path.isNullOrBlank()) return
    val file = File(path)
    if (accepted && file.isFile && file.length() > 0L) return
    runCatching {
        val identifyDir = File(filesDir, "identify")
        if (file.parentFile?.canonicalPath == identifyDir.canonicalPath) {
            file.delete()
        }
    }
}
