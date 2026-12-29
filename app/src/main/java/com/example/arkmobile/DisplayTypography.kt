package com.example.arkmobile

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat

/**
 * Text size multiplies the Android font scale. Headings, bold text, and
 * stronger secondary text are applied once per inflated view.
 */
object DisplayTypography {

    private const val TAG_HEADING = 0x41524B01
    private const val TAG_BOLD = 0x41524B02
    private const val TAG_CONTRAST = 0x41524B03

    fun wrap(base: Context): Context {
        val settings = SettingsManager(base)
        val config = Configuration(base.resources.configuration)
        val scaled = DisplaySchedule.scaledFont(config.fontScale, settings.textScale)
        var changed = kotlin.math.abs(scaled - config.fontScale) > 0.01f
        config.fontScale = scaled
        if (Build.VERSION.SDK_INT >= 31 && settings.boldText) {
            config.fontWeightAdjustment = (config.fontWeightAdjustment + 300).coerceAtMost(1000)
            changed = true
        }
        if (!changed) return base
        return base.createConfigurationContext(config)
    }

    fun apply(root: View, settings: SettingsManager) {
        if (!settings.largerHeadings && !settings.increasedTextContrast && !needsFakeBold(settings)) return
        walk(root, settings)
    }

    private fun needsFakeBold(settings: SettingsManager): Boolean {
        return settings.boldText && Build.VERSION.SDK_INT < 31
    }

    private fun walk(view: View, settings: SettingsManager) {
        if (view is TextView) style(view, settings)
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                walk(view.getChildAt(index), settings)
            }
        }
    }

    private fun style(view: TextView, settings: SettingsManager) {
        if (settings.largerHeadings && view.getTag(TAG_HEADING) != true) {
            val heading = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                17f,
                view.resources.displayMetrics,
            )
            val height = view.layoutParams?.height ?: ViewGroup.LayoutParams.WRAP_CONTENT
            if (view.textSize >= heading && height == ViewGroup.LayoutParams.WRAP_CONTENT) {
                view.setTextSize(TypedValue.COMPLEX_UNIT_PX, view.textSize * 1.08f)
                view.setTag(TAG_HEADING, true)
            }
        }
        if (needsFakeBold(settings) && view.getTag(TAG_BOLD) != true) {
            view.paint.isFakeBoldText = true
            view.setTag(TAG_BOLD, true)
        }
        if (settings.increasedTextContrast && view.getTag(TAG_CONTRAST) != true) {
            val secondary = ContextCompat.getColor(view.context, R.color.text_secondary)
            if (view.currentTextColor == secondary) {
                view.setTextColor(ContextCompat.getColor(view.context, R.color.text_secondary_strong))
                view.setTag(TAG_CONTRAST, true)
            }
        }
    }
}
