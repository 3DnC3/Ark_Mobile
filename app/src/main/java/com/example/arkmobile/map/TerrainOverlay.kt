package com.example.arkmobile.map

import android.graphics.Bitmap
import android.graphics.Color
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.ImageSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import java.io.File
import java.util.zip.GZIPInputStream

/** Flat overlays drawn from downloaded HGT tiles. This is not 3D terrain. */
internal object TerrainOverlay {
    private const val PREFIX = "ark-dem-"

    data class Raster(
        val id: String,
        val west: Double,
        val south: Double,
        val east: Double,
        val north: Double,
        val width: Int,
        val height: Int,
        val pixels: IntArray,
        val opacity: Float,
    )

    data class Prepared(val rasters: List<Raster>, val contours: List<List<LonLat>>)

    fun prepare(directory: File, modes: Set<String>): Prepared {
        if (modes.isEmpty()) return Prepared(emptyList(), emptyList())
        val rasters = ArrayList<Raster>()
        val contours = ArrayList<List<LonLat>>()
        for (record in ElevationFiles.records(directory)) {
            val file = ElevationFiles.fileFor(directory, record.name)
            if (!file.isFile || file.length() != record.bytes) continue
            val cell = cellFromName(record.name) ?: continue
            val heights = runCatching {
                GZIPInputStream(file.inputStream()).use { input ->
                    Skadi.sample(input, Skadi.FULL_WIDTH, Skadi.SAMPLE_STEP)
                }
            }.getOrNull() ?: continue
            val grid = Skadi.gridForCell(cell, heights, Skadi.SAMPLE_STEP)
            val width = grid.width
            fun add(mode: String, pixels: IntArray, opacity: Float) {
                if (mode !in modes || pixels.none { (it ushr 24) != 0 }) return
                rasters += Raster(
                    id = "$PREFIX$mode-${record.name}",
                    west = cell.west,
                    south = cell.south,
                    east = cell.east,
                    north = cell.north,
                    width = width,
                    height = width,
                    pixels = pixels,
                    opacity = opacity,
                )
            }
            if ("elevation" in modes) add("elevation", Skadi.elevationArgb(grid), 0.45f)
            if ("hillshade" in modes) add("hillshade", Skadi.hillshadeArgb(grid), 0.55f)
            if ("slope" in modes) add("slope", Skadi.slopeArgb(grid), 0.5f)
            if ("aspect" in modes) add("aspect", Skadi.aspectArgb(grid), 0.45f)
            if ("contours" in modes) contours += Skadi.contours(grid, 40)
        }
        return Prepared(rasters, contours)
    }

    fun attach(style: Style, prepared: Prepared) {
        clear(style)
        val below = style.layers.firstOrNull { it.id.startsWith("road-") }?.id
        for (raster in prepared.rasters) {
            val bitmap = Bitmap.createBitmap(raster.width, raster.height, Bitmap.Config.ARGB_8888)
            bitmap.setPixels(raster.pixels, 0, raster.width, 0, 0, raster.width, raster.height)
            val quad = LatLngQuad(
                LatLng(raster.north, raster.west),
                LatLng(raster.north, raster.east),
                LatLng(raster.south, raster.east),
                LatLng(raster.south, raster.west),
            )
            style.addSource(ImageSource(raster.id, quad, bitmap))
            val layer = RasterLayer(raster.id + "-layer", raster.id).withProperties(
                PropertyFactory.rasterOpacity(raster.opacity),
            )
            if (below != null) style.addLayerBelow(layer, below) else style.addLayer(layer)
        }
        if (prepared.contours.isNotEmpty()) {
            val features = prepared.contours.map { line ->
                Feature.fromGeometry(LineString.fromLngLats(line.map { point -> Point.fromLngLat(point.lon, point.lat) }))
            }
            style.addSource(GeoJsonSource(PREFIX + "contours", FeatureCollection.fromFeatures(features)))
            style.addLayer(
                LineLayer(PREFIX + "contours-layer", PREFIX + "contours").withProperties(
                    PropertyFactory.lineColor("#6B5A45"),
                    PropertyFactory.lineWidth(1.1f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                ),
            )
        }
    }

    fun clear(style: Style) {
        val layerIds = style.layers.map { it.id }.filter { it.startsWith(PREFIX) }
        for (id in layerIds) runCatching { style.removeLayer(id) }
        val sourceIds = style.sources.map { it.id }.filter { it.startsWith(PREFIX) }
        for (id in sourceIds) runCatching { style.removeSource(id) }
    }

    private fun cellFromName(name: String): Skadi.Cell? {
        if (name.length < 7) return null
        val latSign = if (name[0] == 'N') 1 else if (name[0] == 'S') -1 else return null
        val lat = name.substring(1, 3).toIntOrNull() ?: return null
        val lonSign = if (name[3] == 'E') 1 else if (name[3] == 'W') -1 else return null
        val lon = name.substring(4, 7).toIntOrNull() ?: return null
        return Skadi.Cell(latSign * lat, lonSign * lon)
    }
}
