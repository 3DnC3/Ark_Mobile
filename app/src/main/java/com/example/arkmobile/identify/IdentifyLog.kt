package com.example.arkmobile.identify

import android.content.Context
import android.content.pm.ApplicationInfo
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Durable debug log for the identify flow (files/identify/debug.log),
 * inspectable via run-as during testing. Mirrors the key steps to Timber
 * as well. Best-effort: logging must never break identification.
 *
 * Debug builds only. Appends are serialized and the file rotates once past
 * 1 MB, so a long-lived install cannot grow it without bound.
 */
object IdentifyLog {

    private const val MAX_BYTES = 1_000_000L
    private val lock = Any()

    fun file(context: Context): File =
        File(context.applicationContext.filesDir, "identify/debug.log").apply { parentFile?.mkdirs() }

    fun write(context: Context, message: String) {
        val appContext = context.applicationContext
        if (!isDebuggable(appContext)) return
        synchronized(lock) {
            runCatching {
                val target = file(appContext)
                if (target.length() >= MAX_BYTES) {
                    val rotated = File(target.parentFile, "${target.name}.1")
                    rotated.delete()
                    target.renameTo(rotated)
                }
                val stamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
                target.appendText("[$stamp] $message\n")
            }
        }
    }

    private fun isDebuggable(context: Context): Boolean =
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
}
