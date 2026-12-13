package com.example.arkmobile.identify

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Durable debug log for the identify flow (files/identify/debug.log),
 * inspectable via run-as during testing. Mirrors the key steps to Timber
 * as well. Best-effort: logging must never break identification.
 */
object IdentifyLog {

    fun file(context: Context): File =
        File(context.applicationContext.filesDir, "identify/debug.log").apply { parentFile?.mkdirs() }

    fun write(context: Context, message: String) {
        runCatching {
            val stamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
            file(context).appendText("[$stamp] $message\n")
        }
    }
}
