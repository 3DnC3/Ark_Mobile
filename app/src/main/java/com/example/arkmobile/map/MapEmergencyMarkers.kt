package com.example.arkmobile.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import kotlin.math.roundToInt

/** Glyph drawn inside an emergency marker dot. */
internal enum class MarkerGlyph {
    MALTESE_CROSS,
    SHIELD,
    HOSPITAL_H,
    ROOF,
    DROPLET,
}

/**
 * Agreed color and icon for one emergency map layer. The same values drive
 * the map markers and the symbol shown beside the layer switch.
 */
internal data class MapMarkerStyle(
    val category: String,
    val styleId: String,
    val layerId: String,
    val colorHex: String,
    val imageId: String,
    val glyph: MarkerGlyph,
)

internal object MapEmergencyMarkers {
    // Signal Red
    val FIRE = MapMarkerStyle(
        category = "fire",
        styleId = "opt-fire",
        layerId = "fire-stations",
        colorHex = "#D32F2F",
        imageId = "ark-emergency-fire",
        glyph = MarkerGlyph.MALTESE_CROSS,
    )

    // Royal Blue
    val POLICE = MapMarkerStyle(
        category = "police",
        styleId = "opt-police",
        layerId = "police",
        colorHex = "#4169E1",
        imageId = "ark-emergency-police",
        glyph = MarkerGlyph.SHIELD,
    )

    // Clinical Teal
    val HOSPITAL = MapMarkerStyle(
        category = "hospital",
        styleId = "opt-hospital",
        layerId = "hospitals",
        colorHex = "#0D9488",
        imageId = "ark-emergency-hospital",
        glyph = MarkerGlyph.HOSPITAL_H,
    )

    // Amber/Ochre
    val SHELTER = MapMarkerStyle(
        category = "shelter",
        styleId = "opt-emergency",
        layerId = "emergency-shelters",
        colorHex = "#D99A1E",
        imageId = "ark-emergency-shelter",
        glyph = MarkerGlyph.ROOF,
    )

    // Sky Blue
    val WATER = MapMarkerStyle(
        category = "water",
        styleId = "opt-water",
        layerId = "drinking-water",
        colorHex = "#38BDF8",
        imageId = "ark-emergency-water",
        glyph = MarkerGlyph.DROPLET,
    )

    val ALL: List<MapMarkerStyle> = listOf(FIRE, POLICE, HOSPITAL, SHELTER, WATER)

    fun byCategory(category: String): MapMarkerStyle? = ALL.firstOrNull { it.category == category }

    fun byStyleId(styleId: String): MapMarkerStyle? = ALL.firstOrNull { it.styleId == styleId }

    fun byLayerId(layerId: String): MapMarkerStyle? = ALL.firstOrNull { it.layerId == layerId }

    /** White glyph used above the colored circle layer. Kept at 24 dp so icon-size is density independent. */
    fun glyphBitmap(glyph: MarkerGlyph, density: Float): Bitmap {
        val size = (24f * density).roundToInt().coerceAtLeast(24)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        drawGlyph(canvas, glyph, size / 2f, size / 2f, size * 0.40f, paint)
        return bitmap
    }

    /** Colored dot with the matching white glyph for the map layer settings list. */
    fun markerDrawable(context: Context, marker: MapMarkerStyle, sizeDp: Float = 20f): Drawable {
        val density = context.resources.displayMetrics.density
        val size = (sizeDp * density).roundToInt().coerceAtLeast(8)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = size / 2f
        val cy = size / 2f
        val radius = cx - density
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(marker.colorHex)
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, radius, fill)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF4F0E6.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
        }
        canvas.drawCircle(cx, cy, radius, stroke)
        val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        drawGlyph(canvas, marker.glyph, cx, cy, radius * 0.62f, glyphPaint)
        return BitmapDrawable(context.resources, bitmap)
    }

    private fun drawGlyph(
        canvas: Canvas,
        glyph: MarkerGlyph,
        cx: Float,
        cy: Float,
        radius: Float,
        paint: Paint,
    ) {
        when (glyph) {
            MarkerGlyph.MALTESE_CROSS -> drawMalteseCross(canvas, cx, cy, radius, paint)
            MarkerGlyph.SHIELD -> drawShield(canvas, cx, cy, radius, paint)
            MarkerGlyph.HOSPITAL_H -> drawHospitalH(canvas, cx, cy, radius, paint)
            MarkerGlyph.ROOF -> drawRoof(canvas, cx, cy, radius, paint)
            MarkerGlyph.DROPLET -> drawDroplet(canvas, cx, cy, radius, paint)
        }
    }

    private fun drawMalteseCross(canvas: Canvas, cx: Float, cy: Float, r: Float, paint: Paint) {
        val baseHalf = r * 0.24f
        val outerHalf = r * 0.46f
        val notch = r * 0.68f
        val arm = Path()
        for (quarter in 0 until 4) {
            canvas.save()
            canvas.rotate(quarter * 90f, cx, cy)
            arm.reset()
            arm.moveTo(cx - baseHalf, cy)
            arm.lineTo(cx - outerHalf, cy - r)
            arm.lineTo(cx, cy - notch)
            arm.lineTo(cx + outerHalf, cy - r)
            arm.lineTo(cx + baseHalf, cy)
            arm.close()
            canvas.drawPath(arm, paint)
            canvas.restore()
        }
    }

    private fun drawShield(canvas: Canvas, cx: Float, cy: Float, r: Float, paint: Paint) {
        val half = r * 0.78f
        val top = cy - r * 0.88f
        val shoulder = cy - r * 0.18f
        val bottom = cy + r * 0.95f
        val path = Path().apply {
            moveTo(cx - half, top)
            lineTo(cx + half, top)
            lineTo(cx + half, shoulder)
            cubicTo(cx + half, cy + r * 0.45f, cx + r * 0.35f, cy + r * 0.80f, cx, bottom)
            cubicTo(cx - r * 0.35f, cy + r * 0.80f, cx - half, cy + r * 0.45f, cx - half, shoulder)
            close()
        }
        canvas.drawPath(path, paint)
    }

    private fun drawHospitalH(canvas: Canvas, cx: Float, cy: Float, r: Float, paint: Paint) {
        val halfWidth = r * 0.72f
        val halfHeight = r * 0.82f
        val bar = r * 0.30f
        canvas.drawRect(cx - halfWidth, cy - halfHeight, cx - halfWidth + bar, cy + halfHeight, paint)
        canvas.drawRect(cx + halfWidth - bar, cy - halfHeight, cx + halfWidth, cy + halfHeight, paint)
        canvas.drawRect(cx - halfWidth, cy - bar / 2f, cx + halfWidth, cy + bar / 2f, paint)
    }

    private fun drawRoof(canvas: Canvas, cx: Float, cy: Float, r: Float, paint: Paint) {
        val path = Path().apply {
            moveTo(cx, cy - r * 0.72f)
            lineTo(cx + r * 0.95f, cy)
            lineTo(cx + r * 0.72f, cy + r * 0.28f)
            lineTo(cx, cy - r * 0.32f)
            lineTo(cx - r * 0.72f, cy + r * 0.28f)
            lineTo(cx - r * 0.95f, cy)
            close()
        }
        canvas.drawPath(path, paint)
    }

    private fun drawDroplet(canvas: Canvas, cx: Float, cy: Float, r: Float, paint: Paint) {
        val top = cy - r * 0.88f
        val sideX = r * 0.66f
        val centerY = cy + r * 0.18f
        val bottom = cy + r * 0.88f
        val path = Path().apply {
            moveTo(cx, top)
            cubicTo(cx + r * 0.10f, cy - r * 0.45f, cx + sideX, cy - r * 0.10f, cx + sideX, centerY)
            cubicTo(cx + sideX, cy + r * 0.58f, cx + r * 0.36f, bottom, cx, bottom)
            cubicTo(cx - r * 0.36f, bottom, cx - sideX, cy + r * 0.58f, cx - sideX, centerY)
            cubicTo(cx - sideX, cy - r * 0.10f, cx - r * 0.10f, cy - r * 0.45f, cx, top)
            close()
        }
        canvas.drawPath(path, paint)
    }
}
