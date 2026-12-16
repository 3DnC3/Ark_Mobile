package com.example.arkmobile.synthesize

import android.content.Context

internal object AnswerModelPrefs {
    private const val PREFS = "ark_mobile_prefs"
    private const val KEY = "key_large_answer_model"

    fun allowLarge(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun setAllowLarge(context: Context, allowed: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, allowed).apply()
    }
}
