package com.example.arkmobile

import android.util.TypedValue
import android.view.ScaleGestureDetector
import android.view.View
import android.webkit.WebView
import android.widget.TextView

/** Two-finger zoom for readers that are not already a pinchable WebView. */
object PinchZoom {

    fun webView(webView: WebView) {
        webView.settings.setSupportZoom(true)
        webView.settings.builtInZoomControls = true
        webView.settings.displayZoomControls = false
        webView.settings.useWideViewPort = true
    }

    /** Changes the text size while the finger gesture is on [touchTarget]. */
    fun textSize(touchTarget: View, text: TextView, minSp: Float = 12f, maxSp: Float = 34f) {
        var sizeSp = text.textSize / text.resources.displayMetrics.scaledDensity
        val detector = ScaleGestureDetector(
            touchTarget.context,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    sizeSp = (sizeSp * detector.scaleFactor).coerceIn(minSp, maxSp)
                    text.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
                    return true
                }
            },
        )
        touchTarget.setOnTouchListener { view, event ->
            detector.onTouchEvent(event)
            if (detector.isInProgress) {
                view.parent?.requestDisallowInterceptTouchEvent(true)
            }
            false
        }
    }

    /** Scales [target] in place. Used for tables that are not reflowing text. */
    fun scale(target: View, min: Float = 1f, max: Float = 4f, touchTarget: View = target) {
        val detector = ScaleGestureDetector(
            target.context,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val next = (target.scaleX * detector.scaleFactor).coerceIn(min, max)
                    target.scaleX = next
                    target.scaleY = next
                    target.pivotX = detector.focusX
                    target.pivotY = detector.focusY
                    return true
                }
            },
        )
        touchTarget.setOnTouchListener { view, event ->
            detector.onTouchEvent(event)
            if (detector.isInProgress) {
                view.parent?.requestDisallowInterceptTouchEvent(true)
            }
            false
        }
    }
}
