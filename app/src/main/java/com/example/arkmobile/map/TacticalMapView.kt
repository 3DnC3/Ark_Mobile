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
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.hypot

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
    private var memoryPins: List<MapMemoryPin> = emptyList()
    private var visibleLayers: Set<MapLayer> = MapLayer.entries.toSet()
    private var viewport = BoundingBoxData(
        minLatitude = 37.911717,
        maxLatitude = 39.723043,
        minLongitude = -79.487651,
        maxLongitude = -75.048939,
    )
    private var mapTapListener: ((GeoPointData) -> Unit)? = null
    private var pendingCenter: GeoPointData? = null
    private var isRedFilterActive = false
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private var zoomScale = 1.0f
    private var offsetX = 0f
    private var offsetY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var downX = 0f
    private var downY = 0f
    private var moved = false
    private var scaling = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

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

    private val arrowPaint = Paint().apply {
        color = Color.parseColor("#6FA8FF")
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    private val waypointPaint = Paint().apply {
        color = Color.parseColor("#FF3333")
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    private val pinFill = Paint().apply {
        color = Color.parseColor("#C9C4B6")
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    private val pinStroke = Paint().apply {
        color = Color.parseColor("#10120C")
        style = Paint.Style.STROKE
        strokeWidth = 3f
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
        data.boundingBox?.let { viewport = it.expanded() }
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

    fun setMemoryPins(pins: List<MapMemoryPin>) {
        memoryPins = pins
        invalidate()
    }

    fun setVisibleLayers(layers: Set<MapLayer>) {
        visibleLayers = layers.toSet()
        invalidate()
    }

    fun setViewport(bounds: BoundingBoxData, resetTransform: Boolean = false) {
        viewport = bounds
        if (resetTransform) {
            zoomScale = 1f
            offsetX = 0f
            offsetY = 0f
        }
        invalidate()
    }

    fun centerOn(latitude: Double, longitude: Double) {
        val point = GeoPointData(latitude, longitude)
        if (width == 0 || height == 0) {
            pendingCenter = point
            return
        }
        val (panX, panY) = MapProjection.offsetToCenter(
            point,
            width.toFloat(),
            height.toFloat(),
            viewport,
            zoomScale,
        )
        offsetX = panX
        offsetY = panY
        invalidate()
    }

    fun geoAt(viewX: Float, viewY: Float): GeoPointData? {
        if (width == 0 || height == 0) return null
        return MapProjection.viewToGeo(
            viewX,
            viewY,
            width.toFloat(),
            height.toFloat(),
            offsetX,
            offsetY,
            zoomScale,
            viewport,
        )
    }

    fun setOnMapTapListener(listener: ((GeoPointData) -> Unit)?) {
        mapTapListener = listener
    }

    override fun onDetachedFromWindow() {
        clearRaster()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val pending = pendingCenter ?: return
        pendingCenter = null
        centerOn(pending.latitude, pending.longitude)
    }

    fun setRedFilter(active: Boolean) {
        this.isRedFilterActive = active
        if (isRedFilterActive) {
            gridPaint.color = Color.parseColor("#441111")
            labelPaint.color = Color.parseColor("#AA3333")
            trackPaint.color = Color.parseColor("#FF2222")
            waypointPaint.color = Color.parseColor("#FF5555")
            pinFill.color = Color.parseColor("#FF7777")
            arrowPaint.color = Color.parseColor("#FF4444")
        } else {
            gridPaint.color = Color.parseColor("#334433")
            labelPaint.color = Color.parseColor("#888888")
            trackPaint.color = Color.parseColor("#FF9900")
            waypointPaint.color = Color.parseColor("#FF3333")
            pinFill.color = Color.parseColor("#C9C4B6")
            arrowPaint.color = Color.parseColor("#6FA8FF")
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
        if (scaleDetector.isInProgress) scaling = true

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x
                lastTouchY = event.y
                downX = event.x
                downY = event.y
                moved = false
                scaling = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop) {
                    moved = true
                }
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
            MotionEvent.ACTION_UP -> {
                if (!moved && !scaling) {
                    geoAt(event.x, event.y)?.let { point -> mapTapListener?.invoke(point) }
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

        fun toScreen(point: GeoPointData): Pair<Float, Float> {
            return MapProjection.geoToContent(point, width, height, viewport)
        }

        val overlay = overlayData
        if (overlay != null) {
            for (track in overlay.tracks) {
                if (track.layer !in visibleLayers || track.points.size < 2) continue
                val path = Path()
                val start = toScreen(track.points[0])
                path.moveTo(start.first, start.second)
                for (index in 1 until track.points.size) {
                    val screen = toScreen(track.points[index])
                    path.lineTo(screen.first, screen.second)
                }
                trackPaint.color = layerColor(track.layer)
                canvas.drawPath(path, trackPaint)
                if (track.layer == MapLayer.WATERWAYS) {
                    val vector = HydrographyFlow.arrowVector(track.points, track.flowDir) ?: continue
                    drawFlowArrow(canvas, vector.first, vector.second) { point ->
                        MapProjection.geoToContent(point, width, height, viewport)
                    }
                }
            }

            for (wpt in overlay.waypoints) {
                if (wpt.layer !in visibleLayers) continue
                val screen = toScreen(wpt.position)
                canvas.drawCircle(screen.first, screen.second, 12f, waypointPaint)
                canvas.drawText(wpt.name, screen.first + 16f, screen.second + 8f, labelPaint)
            }
        } else if (rasterTiles.isEmpty() && memoryPins.isEmpty()) {
            canvas.drawText("No Active Overlay Loaded", width / 4f, height / 2f, labelPaint)
        }

        for (pin in memoryPins) {
            val screen = toScreen(GeoPointData(pin.latitude, pin.longitude))
            canvas.drawCircle(screen.first, screen.second, 14f, pinFill)
            canvas.drawCircle(screen.first, screen.second, 14f, pinStroke)
            canvas.drawText(pin.title, screen.first + 18f, screen.second + 8f, labelPaint)
        }

        canvas.restore()
    }

    private fun drawFlowArrow(
        canvas: Canvas,
        tail: GeoPointData,
        head: GeoPointData,
        toScreen: (GeoPointData) -> Pair<Float, Float>,
    ) {
        val start = toScreen(tail)
        val end = toScreen(head)
        val dx = end.first - start.first
        val dy = end.second - start.second
        val length = hypot(dx, dy)
        if (length < 1f) return
        val ux = dx / length
        val uy = dy / length
        val size = 18f
        val px = -uy
        val py = ux
        arrowPaint.color = layerColor(MapLayer.WATERWAYS)
        val path = Path()
        path.moveTo(end.first, end.second)
        path.lineTo(
            end.first - ux * size + px * size * 0.45f,
            end.second - uy * size + py * size * 0.45f,
        )
        path.lineTo(
            end.first - ux * size - px * size * 0.45f,
            end.second - uy * size - py * size * 0.45f,
        )
        path.close()
        canvas.drawPath(path, arrowPaint)
    }

    private fun layerColor(layer: MapLayer): Int {
        if (isRedFilterActive) return Color.parseColor("#FF4444")
        return when (layer) {
            MapLayer.STREETS -> Color.parseColor("#FF9900")
            MapLayer.BUILDINGS -> Color.parseColor("#C9C4B6")
            MapLayer.WATERWAYS -> Color.parseColor("#6FA8FF")
            MapLayer.RAILROAD -> Color.parseColor("#D7A15A")
            MapLayer.POWER -> Color.parseColor("#E6D35C")
            MapLayer.NAMES -> Color.parseColor("#D5D0C4")
        }
    }
}
