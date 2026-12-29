package com.example.arkmobile

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity

/**
 * Shared display behavior: text scale, theme, brightness, and the red filter.
 * Screens keep their own layouts.
 */
open class ArkActivity : AppCompatActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(DisplayTypography.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (SettingsManager(this).reduceVisualEffects) {
            setTheme(R.style.Theme_ArkMobile_Still)
        }
        super.onCreate(savedInstanceState)
    }

    override fun onResume() {
        super.onResume()
        runCatching { DisplayController.apply(this) }
    }

    override fun setContentView(layoutResID: Int) {
        super.setContentView(layoutResID)
        styleText()
    }

    override fun setContentView(view: View?) {
        super.setContentView(view)
        styleText()
    }

    override fun setContentView(view: View?, params: ViewGroup.LayoutParams?) {
        super.setContentView(view, params)
        styleText()
    }

    override fun startActivity(intent: Intent?) {
        super.startActivity(intent)
        suppressTransition()
    }

    override fun startActivity(intent: Intent, options: Bundle?) {
        super.startActivity(intent, options)
        suppressTransition()
    }

    override fun finish() {
        super.finish()
        suppressTransition()
    }

    private fun styleText() {
        runCatching { DisplayTypography.apply(window.decorView, SettingsManager(this)) }
    }

    private fun suppressTransition() {
        if (!SettingsManager(this).reduceVisualEffects) return
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
