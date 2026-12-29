package com.example.arkmobile.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import kotlin.math.roundToInt

/** White glyph drawn inside a layer's colored badge in the layer list. */
internal enum class LayerGlyph {
    ROAD,
    TRAIL,
    RAIL,
    WAVE,
    BUILDING,
    FLAG,
    MOUNTAIN,
    RELIEF,
    SLOPE,
    TREE,
    RIVER,
    LAKE,
    SPRING,
    WETLAND,
    LEAF,
    TENT,
    CABIN,
    FARM,
    BOLT,
    PLANE,
    DOT,
}

/**
 * Colored icon shown after the checkbox for every map layer. Keys are either
 * a [MapLayer.storageKey] for the basic style switches or a catalog layer id.
 * Emergency layers reuse the exact marker colors and glyphs drawn on the map.
 */
internal object MapLayerIcons {
    private data class Spec(val colorHex: String, val glyph: LayerGlyph)

    private val SPECS = mapOf(
        // Basic map switches
        "streets" to Spec("#C27C2E", LayerGlyph.ROAD),
        "trails" to Spec("#5F9848", LayerGlyph.TRAIL),
        "railroad" to Spec("#A6743A", LayerGlyph.RAIL),
        "waterways" to Spec("#3F86B0", LayerGlyph.WAVE),
        "buildings" to Spec("#9C7B5C", LayerGlyph.BUILDING),
        "names" to Spec("#7D879C", LayerGlyph.FLAG),
        "power" to Spec("#B08A2E", LayerGlyph.BOLT),
        "airports" to Spec("#5F7FA6", LayerGlyph.PLANE),

        // Terrain and Navigation
        "elevation" to Spec("#2F9E72", LayerGlyph.MOUNTAIN),
        "hillshade" to Spec("#7D8A9C", LayerGlyph.RELIEF),
        "slope" to Spec("#D9772B", LayerGlyph.SLOPE),
        "forest" to Spec("#2F7A3F", LayerGlyph.TREE),

        // Water
        "rivers" to Spec("#3D9BD9", LayerGlyph.RIVER),
        "lakes" to Spec("#2A9FD6", LayerGlyph.LAKE),
        "springs" to Spec("#4FAFD4", LayerGlyph.SPRING),
        "wetlands" to Spec("#2F7F70", LayerGlyph.WETLAND),

        // Shelter and Resources
        "public-lands" to Spec("#3F7F4A", LayerGlyph.LEAF),
        "campsites" to Spec("#C08A3E", LayerGlyph.TENT),
        "shelters" to Spec("#6A1B9A", LayerGlyph.CABIN),
        "farmland" to Spec("#7C8238", LayerGlyph.FARM),
    )

    private val FALLBACK = Spec("#7A869A", LayerGlyph.DOT)

    fun hasIcon(key: String): Boolean = key in SPECS || MapEmergencyMarkers.byLayerId(key) != null

    fun drawable(context: Context, key: String, sizeDp: Float = 20f): Drawable {
        MapEmergencyMarkers.byLayerId(key)?.let { marker ->
            return MapEmergencyMarkers.markerDrawable(context, marker, sizeDp)
        }
        val spec = SPECS[key] ?: FALLBACK
        val density = context.resources.displayMetrics.density
        val size = (sizeDp * density).roundToInt().coerceAtLeast(8)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = size / 2f
        val cy = size / 2f
        val radius = cx - density
        val badge = Color.parseColor(spec.colorHex)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = badge
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, radius, fill)
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF4F0E6.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
        }
        canvas.drawCircle(cx, cy, radius, ring)
        drawGlyph(canvas, spec.glyph, cx, cy, radius * 0.62f, badge)
        return BitmapDrawable(context.resources, bitmap)
    }

    private fun drawGlyph(canvas: Canvas, glyph: LayerGlyph, cx: Float, cy: Float, r: Float, badge: Int) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
            strokeJoin = Paint.Join.ROUND
        }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = r * 0.24f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val cut = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = badge
            style = Paint.Style.FILL
            strokeJoin = Paint.Join.ROUND
        }
        val cutStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = badge
            style = Paint.Style.STROKE
            strokeWidth = r * 0.20f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        when (glyph) {
            LayerGlyph.ROAD -> {
                val body = Path().apply {
                    moveTo(cx - r * 0.30f, cy - r * 0.95f)
                    lineTo(cx + r * 0.30f, cy - r * 0.95f)
                    lineTo(cx + r * 0.72f, cy + r * 0.95f)
                    lineTo(cx - r * 0.72f, cy + r * 0.95f)
                    close()
                }
                canvas.drawPath(body, fill)
                val dash = r * 0.15f
                canvas.drawRect(cx - dash, cy - r * 0.55f, cx + dash, cy - r * 0.20f, cut)
                canvas.drawRect(cx - dash * 1.15f, cy + r * 0.02f, cx + dash * 1.15f, cy + r * 0.38f, cut)
                canvas.drawRect(cx - dash * 1.3f, cy + r * 0.60f, cx + dash * 1.3f, cy + r * 0.88f, cut)
            }
            LayerGlyph.TRAIL -> {
                val trail = Path().apply {
                    moveTo(cx - r * 0.55f, cy + r * 0.90f)
                    cubicTo(cx - r * 0.10f, cy + r * 0.45f, cx + r * 0.65f, cy + r * 0.30f, cx + r * 0.15f, cy - r * 0.10f)
                    cubicTo(cx - r * 0.35f, cy - r * 0.45f, cx + r * 0.25f, cy - r * 0.55f, cx + r * 0.55f, cy - r * 0.90f)
                }
                val dashed = Paint(stroke).apply {
                    strokeWidth = r * 0.30f
                    pathEffect = DashPathEffect(floatArrayOf(r * 0.48f, r * 0.32f), 0f)
                }
                canvas.drawPath(trail, dashed)
            }
            LayerGlyph.RAIL -> {
                val rail = Paint(stroke).apply { strokeWidth = r * 0.20f }
                canvas.drawLine(cx - r * 0.48f, cy + r * 0.95f, cx - r * 0.28f, cy - r * 0.95f, rail)
                canvas.drawLine(cx + r * 0.48f, cy + r * 0.95f, cx + r * 0.28f, cy - r * 0.95f, rail)
                canvas.drawLine(cx - r * 0.42f, cy - r * 0.50f, cx + r * 0.42f, cy - r * 0.50f, rail)
                canvas.drawLine(cx - r * 0.52f, cy, cx + r * 0.52f, cy, rail)
                canvas.drawLine(cx - r * 0.60f, cy + r * 0.50f, cx + r * 0.60f, cy + r * 0.50f, rail)
            }
            LayerGlyph.WAVE -> {
                val wave = Paint(stroke).apply { strokeWidth = r * 0.24f }
                for (offset in floatArrayOf(-r * 0.38f, r * 0.38f)) {
                    val path = Path().apply {
                        moveTo(cx - r * 0.90f, cy + offset)
                        quadTo(cx - r * 0.45f, cy + offset - r * 0.45f, cx, cy + offset)
                        quadTo(cx + r * 0.45f, cy + offset + r * 0.45f, cx + r * 0.90f, cy + offset)
                    }
                    canvas.drawPath(path, wave)
                }
            }
            LayerGlyph.BUILDING -> {
                canvas.drawRect(cx - r * 0.82f, cy - r * 0.95f, cx - r * 0.08f, cy + r * 0.90f, fill)
                canvas.drawRect(cx + r * 0.04f, cy - r * 0.25f, cx + r * 0.82f, cy + r * 0.90f, fill)
                canvas.drawRect(cx - r * 0.66f, cy - r * 0.68f, cx - r * 0.42f, cy - r * 0.40f, cut)
                canvas.drawRect(cx - r * 0.66f, cy - r * 0.22f, cx - r * 0.42f, cy + r * 0.06f, cut)
                canvas.drawRect(cx - r * 0.40f, cy + r * 0.40f, cx - r * 0.14f, cy + r * 0.90f, cut)
                canvas.drawRect(cx + r * 0.26f, cy + r * 0.30f, cx + r * 0.58f, cy + r * 0.90f, cut)
            }
            LayerGlyph.FLAG -> {
                val pole = Paint(stroke).apply { strokeWidth = r * 0.24f }
                canvas.drawLine(cx - r * 0.55f, cy - r * 0.95f, cx - r * 0.55f, cy + r * 0.95f, pole)
                val flag = Path().apply {
                    moveTo(cx - r * 0.48f, cy - r * 0.90f)
                    lineTo(cx + r * 0.85f, cy - r * 0.48f)
                    lineTo(cx - r * 0.48f, cy - r * 0.02f)
                    close()
                }
                canvas.drawPath(flag, fill)
            }
            LayerGlyph.MOUNTAIN -> {
                val peaks = Path().apply {
                    moveTo(cx - r * 0.95f, cy + r * 0.85f)
                    lineTo(cx - r * 0.30f, cy - r * 0.45f)
                    lineTo(cx - r * 0.05f, cy - r * 0.05f)
                    lineTo(cx + r * 0.32f, cy - r * 0.90f)
                    lineTo(cx + r * 0.95f, cy + r * 0.85f)
                    close()
                }
                canvas.drawPath(peaks, fill)
            }
            LayerGlyph.RELIEF -> {
                val peak = Path().apply {
                    moveTo(cx - r * 0.90f, cy + r * 0.85f)
                    lineTo(cx + r * 0.05f, cy - r * 0.95f)
                    lineTo(cx + r * 0.95f, cy + r * 0.85f)
                    close()
                }
                canvas.drawPath(peak, fill)
                val shade = Paint(cutStroke).apply { strokeWidth = r * 0.20f }
                canvas.drawLine(cx + r * 0.20f, cy - r * 0.45f, cx + r * 0.38f, cy + r * 0.10f, shade)
                canvas.drawLine(cx + r * 0.48f, cy - r * 0.05f, cx + r * 0.74f, cy + r * 0.60f, shade)
            }
            LayerGlyph.SLOPE -> {
                val ramp = Paint(stroke).apply {
                    strokeWidth = r * 0.26f
                    strokeJoin = Paint.Join.ROUND
                }
                val wedge = Path().apply {
                    moveTo(cx - r * 0.85f, cy - r * 0.80f)
                    lineTo(cx - r * 0.85f, cy + r * 0.80f)
                    lineTo(cx + r * 0.85f, cy + r * 0.80f)
                    close()
                }
                canvas.drawPath(wedge, ramp)
            }
            LayerGlyph.TREE -> {
                val crown = Path().apply {
                    moveTo(cx, cy - r * 0.95f)
                    lineTo(cx - r * 0.72f, cy + r * 0.18f)
                    lineTo(cx + r * 0.72f, cy + r * 0.18f)
                    close()
                }
                canvas.drawPath(crown, fill)
                canvas.drawRect(cx - r * 0.18f, cy + r * 0.15f, cx + r * 0.18f, cy + r * 0.92f, fill)
            }
            LayerGlyph.RIVER -> {
                val flow = Paint(stroke).apply { strokeWidth = r * 0.34f }
                val path = Path().apply {
                    moveTo(cx + r * 0.55f, cy - r * 0.92f)
                    cubicTo(cx - r * 0.85f, cy - r * 0.45f, cx + r * 0.85f, cy + r * 0.20f, cx - r * 0.25f, cy + r * 0.55f)
                    lineTo(cx - r * 0.62f, cy + r * 0.92f)
                }
                canvas.drawPath(path, flow)
            }
            LayerGlyph.LAKE -> {
                canvas.drawOval(RectF(cx - r * 0.95f, cy - r * 0.40f, cx + r * 0.55f, cy + r * 0.55f), fill)
                canvas.drawOval(RectF(cx - r * 0.25f, cy - r * 0.70f, cx + r * 0.90f, cy + r * 0.55f), fill)
                val highlight = Paint(cutStroke).apply { strokeWidth = r * 0.18f }
                canvas.drawLine(cx - r * 0.35f, cy + r * 0.08f, cx + r * 0.20f, cy + r * 0.08f, highlight)
            }
            LayerGlyph.SPRING -> {
                val ring = Paint(stroke).apply {
                    strokeWidth = r * 0.22f
                    style = Paint.Style.STROKE
                }
                canvas.drawCircle(cx, cy, r * 0.80f, ring)
                canvas.drawCircle(cx, cy, r * 0.42f, ring)
                canvas.drawCircle(cx, cy, r * 0.16f, fill)
            }
            LayerGlyph.WETLAND -> {
                val stem = Paint(stroke).apply { strokeWidth = r * 0.20f }
                canvas.drawLine(cx - r * 0.42f, cy + r * 0.88f, cx - r * 0.42f, cy - r * 0.35f, stem)
                canvas.drawLine(cx, cy + r * 0.88f, cx, cy - r * 0.85f, stem)
                canvas.drawLine(cx + r * 0.42f, cy + r * 0.88f, cx + r * 0.42f, cy - r * 0.15f, stem)
                canvas.drawOval(RectF(cx - r * 0.55f, cy - r * 0.42f, cx - r * 0.29f, cy - r * 0.02f), fill)
                canvas.drawOval(RectF(cx - r * 0.13f, cy - r * 0.88f, cx + r * 0.13f, cy - r * 0.42f), fill)
                canvas.drawOval(RectF(cx + r * 0.29f, cy - r * 0.22f, cx + r * 0.55f, cy + r * 0.16f), fill)
            }
            LayerGlyph.LEAF -> {
                val leaf = Path().apply {
                    moveTo(cx - r * 0.75f, cy + r * 0.75f)
                    cubicTo(cx - r * 0.95f, cy - r * 0.25f, cx - r * 0.15f, cy - r * 0.95f, cx + r * 0.80f, cy - r * 0.80f)
                    cubicTo(cx + r * 0.75f, cy + r * 0.15f, cx + r * 0.15f, cy + r * 0.80f, cx - r * 0.75f, cy + r * 0.75f)
                    close()
                }
                canvas.drawPath(leaf, fill)
                val vein = Paint(cutStroke).apply { strokeWidth = r * 0.18f }
                canvas.drawLine(cx - r * 0.55f, cy + r * 0.55f, cx + r * 0.45f, cy - r * 0.45f, vein)
            }
            LayerGlyph.TENT -> {
                val tent = Path().apply {
                    moveTo(cx, cy - r * 0.90f)
                    lineTo(cx - r * 0.95f, cy + r * 0.82f)
                    lineTo(cx + r * 0.95f, cy + r * 0.82f)
                    close()
                }
                canvas.drawPath(tent, fill)
                val door = Path().apply {
                    moveTo(cx, cy + r * 0.82f)
                    lineTo(cx - r * 0.28f, cy + r * 0.82f)
                    lineTo(cx, cy + r * 0.02f)
                    lineTo(cx + r * 0.28f, cy + r * 0.82f)
                    close()
                }
                canvas.drawPath(door, cut)
            }
            LayerGlyph.CABIN -> {
                val roof = Path().apply {
                    moveTo(cx - r * 0.95f, cy - r * 0.05f)
                    lineTo(cx, cy - r * 0.95f)
                    lineTo(cx + r * 0.95f, cy - r * 0.05f)
                    close()
                }
                canvas.drawPath(roof, fill)
                canvas.drawRect(cx - r * 0.72f, cy - r * 0.10f, cx + r * 0.72f, cy + r * 0.88f, fill)
                val seam = Paint(cutStroke).apply { strokeWidth = r * 0.14f }
                canvas.drawLine(cx - r * 0.78f, cy - r * 0.06f, cx + r * 0.78f, cy - r * 0.06f, seam)
                canvas.drawRect(cx - r * 0.24f, cy + r * 0.28f, cx + r * 0.24f, cy + r * 0.88f, cut)
            }
            LayerGlyph.FARM -> {
                val stem = Paint(stroke).apply { strokeWidth = r * 0.20f }
                canvas.drawLine(cx, cy + r * 0.90f, cx, cy - r * 0.30f, stem)
                canvas.save()
                canvas.rotate(-35f, cx - r * 0.32f, cy + r * 0.08f)
                canvas.drawOval(RectF(cx - r * 0.62f, cy - r * 0.06f, cx - r * 0.02f, cy + r * 0.22f), fill)
                canvas.restore()
                canvas.save()
                canvas.rotate(35f, cx + r * 0.32f, cy - r * 0.22f)
                canvas.drawOval(RectF(cx + r * 0.02f, cy - r * 0.36f, cx + r * 0.62f, cy - r * 0.08f), fill)
                canvas.restore()
                canvas.drawOval(RectF(cx - r * 0.16f, cy - r * 0.86f, cx + r * 0.16f, cy - r * 0.34f), fill)
            }
            LayerGlyph.BOLT -> {
                val bolt = Path().apply {
                    moveTo(cx + r * 0.25f, cy - r * 0.95f)
                    lineTo(cx - r * 0.55f, cy + r * 0.10f)
                    lineTo(cx - r * 0.05f, cy + r * 0.10f)
                    lineTo(cx - r * 0.25f, cy + r * 0.95f)
                    lineTo(cx + r * 0.55f, cy - r * 0.15f)
                    lineTo(cx + r * 0.05f, cy - r * 0.15f)
                    close()
                }
                canvas.drawPath(bolt, fill)
            }
            LayerGlyph.PLANE -> {
                val plane = Path().apply {
                    moveTo(cx, cy - r * 0.95f)
                    lineTo(cx + r * 0.16f, cy - r * 0.35f)
                    lineTo(cx + r * 0.90f, cy + r * 0.15f)
                    lineTo(cx + r * 0.90f, cy + r * 0.42f)
                    lineTo(cx + r * 0.16f, cy + r * 0.15f)
                    lineTo(cx + r * 0.16f, cy + r * 0.55f)
                    lineTo(cx + r * 0.42f, cy + r * 0.80f)
                    lineTo(cx + r * 0.42f, cy + r * 0.95f)
                    lineTo(cx, cy + r * 0.75f)
                    lineTo(cx - r * 0.42f, cy + r * 0.95f)
                    lineTo(cx - r * 0.42f, cy + r * 0.80f)
                    lineTo(cx - r * 0.16f, cy + r * 0.55f)
                    lineTo(cx - r * 0.16f, cy + r * 0.15f)
                    lineTo(cx - r * 0.90f, cy + r * 0.42f)
                    lineTo(cx - r * 0.90f, cy + r * 0.15f)
                    lineTo(cx - r * 0.16f, cy - r * 0.35f)
                    close()
                }
                canvas.drawPath(plane, fill)
            }
            LayerGlyph.DOT -> {
                canvas.drawCircle(cx, cy, r * 0.45f, fill)
            }
        }
    }
}
