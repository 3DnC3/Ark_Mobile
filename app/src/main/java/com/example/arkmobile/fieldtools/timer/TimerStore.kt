package com.example.arkmobile.fieldtools.timer

import android.content.Context

class TimerStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun loadTimers(): List<Countdown> =
        prefs.getString(KEY_TIMERS, null).orEmpty().lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { decodeCountdown(it) }
            .toList()

    fun saveTimers(timers: List<Countdown>) {
        prefs.edit().putString(KEY_TIMERS, timers.joinToString("\n") { encodeCountdown(it) }).apply()
    }

    fun loadStopwatch(): Stopwatch = prefs.getString(KEY_STOPWATCH, null)?.let { decodeStopwatch(it) } ?: Stopwatch()

    fun saveStopwatch(stopwatch: Stopwatch) {
        prefs.edit().putString(KEY_STOPWATCH, encodeStopwatch(stopwatch)).apply()
    }

    companion object {
        const val PREFS = "ark_field_tools"
        private const val KEY_TIMERS = "timers"
        private const val KEY_STOPWATCH = "stopwatch"
    }
}
