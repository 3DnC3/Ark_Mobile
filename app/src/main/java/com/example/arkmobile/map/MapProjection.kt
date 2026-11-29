package com.example.arkmobile.map

/**
 * Converts between view pixels, the map canvas, and latitude/longitude.
 *
 * The plot is an inset of the view. Pan and zoom match [TacticalMapView]:
 * scale around the view center, then translate by the pan offset.
 */
object MapProjection {

    const val INSET_FRACTION = 0.15f
    const val PLOT_FRACTION = 0.70f

    fun viewToGeo(
        viewX: Float,
        viewY: Float,
        width: Float,
        height: Float,
        offsetX: Float,
        offsetY: Float,
        zoom: Float,
        bounds: BoundingBoxData,
    ): GeoPointData {
        val (contentX, contentY) = viewToContent(viewX, viewY, width, height, offsetX, offsetY, zoom)
        return contentToGeo(contentX, contentY, width, height, bounds)
    }

    fun viewToContent(
        viewX: Float,
        viewY: Float,
        width: Float,
        height: Float,
        offsetX: Float,
        offsetY: Float,
        zoom: Float,
    ): Pair<Float, Float> {
        val pivotX = width / 2f
        val pivotY = height / 2f
        val safeZoom = if (zoom == 0f) 1f else zoom
        val contentX = (viewX - offsetX - pivotX) / safeZoom + pivotX
        val contentY = (viewY - offsetY - pivotY) / safeZoom + pivotY
        return contentX to contentY
    }

    fun contentToGeo(
        contentX: Float,
        contentY: Float,
        width: Float,
        height: Float,
        bounds: BoundingBoxData,
    ): GeoPointData {
        val plotLeft = width * INSET_FRACTION
        val plotTop = height * INSET_FRACTION
        val plotWidth = width * PLOT_FRACTION
        val plotHeight = height * PLOT_FRACTION
        val normX = if (plotWidth == 0f) 0.5 else ((contentX - plotLeft) / plotWidth).toDouble()
        val normY = if (plotHeight == 0f) 0.5 else ((contentY - plotTop) / plotHeight).toDouble()
        val lonSpan = bounds.maxLongitude - bounds.minLongitude
        val latSpan = bounds.maxLatitude - bounds.minLatitude
        val longitude = if (lonSpan == 0.0) bounds.minLongitude else bounds.minLongitude + normX * lonSpan
        val latitude = if (latSpan == 0.0) bounds.maxLatitude else bounds.maxLatitude - normY * latSpan
        return GeoPointData(latitude, longitude)
    }

    fun geoToContent(
        point: GeoPointData,
        width: Float,
        height: Float,
        bounds: BoundingBoxData,
    ): Pair<Float, Float> {
        val plotLeft = width * INSET_FRACTION
        val plotTop = height * INSET_FRACTION
        val plotWidth = width * PLOT_FRACTION
        val plotHeight = height * PLOT_FRACTION
        val lonSpan = bounds.maxLongitude - bounds.minLongitude
        val latSpan = bounds.maxLatitude - bounds.minLatitude
        val normX = if (lonSpan == 0.0) 0.5 else (point.longitude - bounds.minLongitude) / lonSpan
        val normY = if (latSpan == 0.0) 0.5 else (bounds.maxLatitude - point.latitude) / latSpan
        val contentX = plotLeft + (normX * plotWidth).toFloat()
        val contentY = plotTop + (normY * plotHeight).toFloat()
        return contentX to contentY
    }

    /** Pan offset that places [point] at the center of the view. */
    fun offsetToCenter(
        point: GeoPointData,
        width: Float,
        height: Float,
        bounds: BoundingBoxData,
        zoom: Float,
    ): Pair<Float, Float> {
        val (contentX, contentY) = geoToContent(point, width, height, bounds)
        val pivotX = width / 2f
        val pivotY = height / 2f
        val offsetX = -(contentX - pivotX) * zoom
        val offsetY = -(contentY - pivotY) * zoom
        return offsetX to offsetY
    }
}
