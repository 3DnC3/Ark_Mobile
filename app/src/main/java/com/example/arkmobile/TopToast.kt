package com.example.arkmobile

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Drop-in replacement for [Toast] that shows the message as a banner at the
 * top of the activity instead of Android's bottom toast pop-up.
 *
 * Android 11+ ignores gravity for system text toasts, so the banner is added
 * to the activity's decor view where it can always sit at the top.
 */
class TopToast private constructor(
    private val context: Context,
    private val message: CharSequence,
    private val duration: Int,
) {

    fun show() {
        val activity = context.findActivity()
        val decor = activity?.window?.decorView as? ViewGroup
        if (activity == null || decor == null || activity.isFinishing || activity.isDestroyed) {
            Toast.makeText(context, message, duration).show()
            return
        }

        mainHandler.removeCallbacksAndMessages(null)
        decor.findViewWithTag<View>(TAG)?.let { previous ->
            (previous.parent as? ViewGroup)?.removeView(previous)
        }

        val density = activity.resources.displayMetrics.density
        val statusBarHeight = statusBarHeight(activity)
        val banner = TextView(activity).apply {
            tag = TAG
            text = message
            setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
            textSize = 14f
            gravity = Gravity.CENTER
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            setPadding(
                (16 * density).toInt(),
                (11 * density).toInt(),
                (16 * density).toInt(),
                (11 * density).toInt(),
            )
            background = GradientDrawable().apply {
                cornerRadius = 14 * density
                setColor(ContextCompat.getColor(activity, R.color.card_bg))
                setStroke(
                    (1.5f * density).toInt().coerceAtLeast(1),
                    ContextCompat.getColor(activity, R.color.amber_accent),
                )
            }
            elevation = 16 * density
            alpha = 0f
            translationY = -8 * density
        }
        val params = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL,
        ).apply {
            setMargins(
                (16 * density).toInt(),
                statusBarHeight + (10 * density).toInt(),
                (16 * density).toInt(),
                0,
            )
        }
        decor.addView(banner, params)
        banner.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(160L)
            .start()

        val visibleMs = if (duration == Toast.LENGTH_LONG) 3500L else 2000L
        mainHandler.postDelayed({
            if (banner.parent == null) return@postDelayed
            banner.animate()
                .alpha(0f)
                .translationY(-8 * density)
                .setDuration(160L)
                .withEndAction {
                    (banner.parent as? ViewGroup)?.removeView(banner)
                }
                .start()
        }, visibleMs)
    }

    private fun Context.findActivity(): Activity? {
        var current: Context? = this
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }

    private fun statusBarHeight(activity: Activity): Int {
        val window = activity.window ?: return 0
        val insetsTop = ViewCompat.getRootWindowInsets(window.decorView)
            ?.getInsets(WindowInsetsCompat.Type.statusBars())?.top
            ?: 0
        if (insetsTop > 0) return insetsTop
        val id = activity.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) activity.resources.getDimensionPixelSize(id) else 0
    }

    companion object {
        private const val TAG = "ark_top_toast"
        private val mainHandler = Handler(Looper.getMainLooper())

        fun makeText(context: Context, text: CharSequence, duration: Int): TopToast =
            TopToast(context, text, duration)

        fun makeText(context: Context, @StringRes resId: Int, duration: Int): TopToast =
            TopToast(context, context.getText(resId), duration)
    }
}
