package com.example.arkmobile.map

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View

/**
 * Custom 100% offline tactical map view rendering coordinate grid, waypoints, and vector track polylines.
 */
class TacticalMapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var overlayData: MapOverlayData? = null
    private var rasterTiles: List<PlacedRasterTile> = emptyList()
    private var isRedFilterActive = false
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private var zoomScale = 1.0f
    private var offsetX = 0f
    private var offsetY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f

    private val gridPaint = Paint().apply {
        color = Color.parseColor("#334433")
        strokeWidth = 2f
        style = Paint.Style.STROKE
    }

    private val labelPaint = Paint().apply {
        color = Color.parseColor("#888888")
        textSize = 28f
        isAntiAlias = true
    }

    private val trackPaint = Paint().apply {
        color = Color.parseColor("#FF9900")
        strokeWidth = 6f
        style = Paint.Style.STROKE
        isAntiAlias = true
    }

    private val waypointPaint = Paint().apply {
        color = Color.parseColor("#FF3333")
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoomScale *= detector.scaleFactor
            zoomScale = zoomScale.coerceIn(0.5f, 5.0f)
            invalidate()
            return true
        }
    })

    fun setOverlayData(data: MapOverlayData) {
        this.overlayData = data
        invalidate()
    }

    fun clearOverlay() {
        overlayData = null
        invalidate()
    }

    fun setRasterTiles(tiles: List<PlacedRasterTile>) {
        val previous = rasterTiles
        rasterTiles = tiles
        previous.forEach { tile ->
            if (tiles.none { it.bitmap === tile.bitmap }) {
                tile.bitmap.recycle()
            }
        }
        invalidate()
    }

    fun clearRaster() {
        rasterTiles.forEach { it.bitmap.recycle() }
        rasterTiles = emptyList()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        clearRaster()
        super.onDetachedFromWindow()
    }

    fun setRedFilter(active: Boolean) {
        this.isRedFilterActive = active
        if (isRedFilterActive) {
            gridPaint.color = Color.parseColor("#441111")
            labelPaint.color = Color.parseColor("#AA3333")
            trackPaint.color = Color.parseColor("#FF2222")
            waypointPaint.color = Color.parseColor("#FF5555")
        } else {
            gridPaint.color = Color.parseColor("#334433")
            labelPaint.color = Color.parseColor("#888888")
            trackPaint.color = Color.parseColor("#FF9900")
            waypointPaint.color = Color.parseColor("#FF3333")
        }
        invalidate()
    }

    fun zoomIn() {
        zoomScale = (zoomScale * 1.25f).coerceAtMost(5.0f)
        invalidate()
    }

    fun zoomOut() {
        zoomScale = (zoomScale / 1.25f).coerceAtLeast(0.5f)
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x
                lastTouchY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress) {
                    val dx = event.x - lastTouchX
                    val dy = event.y - lastTouchY
                    offsetX += dx
                    offsetY += dy
                    lastTouchX = event.x
                    lastTouchY = event.y
                    invalidate()
                }
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val width = canvas.width.toFloat()
        val height = canvas.height.toFloat()

        canvas.save()
        canvas.translate(offsetX, offsetY)
        canvas.scale(zoomScale, zoomScale, width / 2f, height / 2f)

        // Draw Tactical Grid
        val step = 100f
        var x = 0f
        while (x < width * 2) {
            canvas.drawLine(x, -height, x, height * 2, gridPaint)
            x += step
        }
        var y = 0f
        while (y < height * 2) {
            canvas.drawLine(-width, y, width * 2, y, gridPaint)
            y += step
        }

        if (rasterTiles.isNotEmpty()) {
            val tileSize = minOf(width, height) / 3f
            for (tile in rasterTiles) {
                if (tile.bitmap.isRecycled) continue
                val left = tile.gridX * tileSize + width * 0.05f
                val top = tile.gridY * tileSize + height * 0.05f
                canvas.drawBitmap(
                    tile.bitmap,
                    null,
                    RectF(left, top, left + tileSize, top + tileSize),
                    bitmapPaint,
                )
            }
        }

        val overlay = overlayData
        if (overlay != null) {
            val bounds = overlay.boundingBox ?: BoundingBoxData(37.7, 37.8, -122.5, -122.4)
            val minLat = bounds.minLatitude
            val maxLat = bounds.maxLatitude
            val minLon = bounds.minLongitude
            val maxLon = bounds.maxLongitude

            // Helper to map Lat/Lon to canvas coordinates
            fun toScreenX(lon: Double): Float {
                val norm = if (maxLon != minLon) (lon - minLon) / (maxLon - minLon) else 0.5
                return (norm * (width * 0.7) + width * 0.15).toFloat()
            }

            fun toScreenY(lat: Double): Float {
                val norm = if (maxLat != minLat) (maxLat - lat) / (maxLat - minLat) else 0.5
                return (norm * (height * 0.7) + height * 0.15).toFloat()
            }

            // Draw Tracks / Polylines
            for (track in overlay.tracks) {
                if (track.points.size >= 2) {
                    val path = Path()
                    val startPt = track.points[0]
                    path.moveTo(toScreenX(startPt.longitude), toScreenY(startPt.latitude))
                    for (i in 1 until track.points.size) {
                        val pt = track.points[i]
                        path.lineTo(toScreenX(pt.longitude), toScreenY(pt.latitude))
                    }
                    canvas.drawPath(path, trackPaint)
                }
            }

            // Draw Waypoints
            for (wpt in overlay.waypoints) {
                val sx = toScreenX(wpt.position.longitude)
                val sy = toScreenY(wpt.position.latitude)
                canvas.drawCircle(sx, sy, 12f, waypointPaint)
                canvas.drawText(wpt.name, sx + 16f, sy + 8f, labelPaint)
            }
        } else if (rasterTiles.isEmpty()) {
            canvas.drawText("No Active Overlay Loaded", width / 4f, height / 2f, labelPaint)
        }

        canvas.restore()
    }
}
