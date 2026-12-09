package com.example.arkmobile.map

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Thin, non-obstructive compass ring locked to map north. North is drawn at the top of this view.
 * The view is centered at (width / 2, height / 2) so that the heading marker arrow
 * at the center of the map sits exactly in the middle of the compass ring.
 */
class MapCompassView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val density = resources.displayMetrics.density

    // Dark outline shadow for high contrast over any map background
    private val ringOutline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(160, 12, 9, 6)
        strokeWidth = 3.6f * density
    }

    // Thin main ring line
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(220, 230, 161, 92) // Amber accent matching theme
        strokeWidth = 1.8f * density
    }

    // Tick mark dark outline
    private val tickOutline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(160, 12, 9, 6)
        strokeWidth = 3.2f * density
    }

    // Regular tick mark
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.rgb(255, 244, 220)
        strokeWidth = 1.6f * density
    }

    // North tick mark (red)
    private val northTick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.rgb(255, 82, 82)
        strokeWidth = 2.2f * density
    }

    // Label outline for text legibility over map features
    private val labelOutline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-bold", Typeface.BOLD)
        textSize = 14f * density
        color = Color.argb(220, 12, 9, 6)
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
    }

    // Regular cardinal text label
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-bold", Typeface.BOLD)
        textSize = 14f * density
        color = Color.rgb(255, 244, 220)
    }

    // Ordinal text label (slightly smaller)
    private val ordinalLabelOutline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = 11f * density
        color = Color.argb(220, 12, 9, 6)
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * density
    }

    private val ordinalLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = 11f * density
        color = Color.argb(230, 230, 161, 92)
    }

    // North label (bold red)
    private val northLabelOutline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        textSize = 15f * density
        color = Color.argb(220, 12, 9, 6)
        style = Paint.Style.STROKE
        strokeWidth = 2.8f * density
    }

    private val northLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        textSize = 15f * density
        color = Color.rgb(255, 82, 82)
    }

    init {
        setWillNotDraw(false)
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) performClick()
        return false
    }

    override fun performClick(): Boolean {
        super.performClick()
        return false
    }

    override fun onDraw(canvas: Canvas) {
        if ((width <= 0) || (height <= 0)) return

        val cx = width / 2f
        val cy = height / 2f

        val margin = 24f * density
        val maxRadiusW = (width / 2f) - margin
        val maxRadiusH = (height / 2f) - margin
        val outerRadius = min(maxRadiusW, maxRadiusH)
        if (outerRadius < (40f * density)) return

        // Draw thin ring with dark outline shadow for contrast
        canvas.drawCircle(cx, cy, outerRadius, ringOutline)
        canvas.drawCircle(cx, cy, outerRadius, ring)

        val cardinalTickLen = 10f * density
        val ordinalTickLen = 7f * density
        val minorTickLen = 4f * density

        for (step in 0 until MARKS) {
            val angleDeg = step * STEP_DEGREES
            val radians = Math.toRadians(angleDeg - 90.0)
            val dx = cos(radians).toFloat()
            val dy = sin(radians).toFloat()

            val isCardinal = step % 4 == 0
            val isOrdinal = step % 2 == 0 && !isCardinal
            val isNorth = step == 0

            val tickLen = when {
                isCardinal -> cardinalTickLen
                isOrdinal -> ordinalTickLen
                else -> minorTickLen
            }

            // Draw tick mark
            val tPaint = if (isNorth) northTick else tick
            drawSpoke(canvas, cx, cy, dx, dy, outerRadius, tickLen, tPaint)

            // Draw text labels for Cardinals and Ordinals
            if (isCardinal || isOrdinal) {
                val text = LABELS[step]
                if (text != null) {
                    val labelRadius = outerRadius - tickLen - 10f * density
                    val (lPaint, lOutline) = when {
                        isNorth -> northLabel to northLabelOutline
                        isCardinal -> label to labelOutline
                        else -> ordinalLabel to ordinalLabelOutline
                    }

                    val x = cx + dx * labelRadius
                    val baselineShift = (lPaint.ascent() + lPaint.descent()) / 2f
                    val y = cy + dy * labelRadius - baselineShift

                    canvas.drawText(text, x, y, lOutline)
                    canvas.drawText(text, x, y, lPaint)
                }
            }
        }
    }

    private fun drawSpoke(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        dx: Float,
        dy: Float,
        radius: Float,
        length: Float,
        paint: Paint,
    ) {
        if (length <= 0f) return
        val xOuter = cx + dx * radius
        val yOuter = cy + dy * radius
        val xInner = cx + dx * (radius - length)
        val yInner = cy + dy * (radius - length)

        canvas.drawLine(xOuter, yOuter, xInner, yInner, tickOutline)
        canvas.drawLine(xOuter, yOuter, xInner, yInner, paint)
    }

    private companion object {
        const val MARKS = 16
        const val STEP_DEGREES = 22.5
        val LABELS = arrayOf(
            "N", null, "NE", null,
            "E", null, "SE", null,
            "S", null, "SW", null,
            "W", null, "NW", null,
        )
    }
}

