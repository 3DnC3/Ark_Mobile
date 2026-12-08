package com.example.arkmobile

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/**
 * Placeholder container screen for home-screen sections that do not have a
 * destination yet (e.g. Tools, Locker). Opened with the section's title;
 * replace usage with a real screen as features land.
 */
class EmptyContainerActivity : AppCompatActivity() {

    private var isRedFilterActive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_empty_container)

        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false)
        val titleResId = intent.getIntExtra(EXTRA_TITLE_RES_ID, 0)

        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }
        if (titleResId != 0) {
            findViewById<TextView>(R.id.tv_container_title).text = getString(titleResId)
        }

        applyThemeColors()
    }

    private fun applyThemeColors() {
        val accentColor = ContextCompat.getColor(this, R.color.amber_accent)
        val bgColor = ContextCompat.getColor(this, R.color.bg_dark)

        findViewById<LinearLayout>(R.id.root_container_layout).setBackgroundColor(bgColor)
        findViewById<ImageButton>(R.id.btn_back).imageTintList = ColorStateList.valueOf(accentColor)
        findViewById<TextView>(R.id.tv_container_title).setTextColor(accentColor)

        ScreenDisplay.apply(window, SettingsManager(this), isRedFilterActive, bgColor)
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"
        private const val EXTRA_TITLE_RES_ID = "extra_title_res_id"

        fun createIntent(
            context: Context,
            isRedFilterActive: Boolean,
            @StringRes titleResId: Int,
        ): Intent {
            return Intent(context, EmptyContainerActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
                putExtra(EXTRA_TITLE_RES_ID, titleResId)
            }
        }
    }
}
