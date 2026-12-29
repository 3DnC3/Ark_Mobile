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
import java.io.BufferedInputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.stream.Collectors
import java.util.zip.GZIPInputStream

/** Flat overlays drawn from downloaded HGT tiles. This is not 3D terrain. */
internal object TerrainOverlay {
    private const val PREFIX = "ark-dem-"
    private const val MAX_GRID_CACHE = 96
    private val gridCache = ConcurrentHashMap<String, Skadi.Grid>()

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

    private data class TileResult(
        val rasters: List<Raster>,
        val contours: List<List<LonLat>>,
    )

    fun prepare(directory: File, modes: Set<String>): Prepared {
        if (modes.isEmpty()) return Prepared(emptyList(), emptyList())
        if (gridCache.size > MAX_GRID_CACHE) gridCache.clear()
        val results = ElevationFiles.records(directory).parallelStream().map { record ->
            val file = ElevationFiles.fileFor(directory, record.name)
            if (!file.isFile || file.length() != record.bytes) return@map TileResult(emptyList(), emptyList())
            val cell = cellFromName(record.name) ?: return@map TileResult(emptyList(), emptyList())
            val grid = gridFor(record, file, cell) ?: return@map TileResult(emptyList(), emptyList())
            val width = grid.width
            val tileRasters = ArrayList<Raster>()
            fun add(mode: String, pixels: IntArray, opacity: Float) {
                if (mode !in modes || pixels.none { (it ushr 24) != 0 }) return
                tileRasters += Raster(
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
            if ("elevation" in modes) add("elevation", Skadi.elevationArgb(grid), 0.55f)
            if ("hillshade" in modes) add("hillshade", Skadi.hillshadeArgb(grid), 0.45f)
            if ("slope" in modes) add("slope", Skadi.slopeArgb(grid), 0.55f)
            if ("aspect" in modes) add("aspect", Skadi.aspectArgb(grid), 0.45f)
            val contours = if ("contours" in modes) Skadi.contours(grid, 40) else emptyList()
            TileResult(tileRasters, contours)
        }.collect(Collectors.toList())
        val rasters = ArrayList<Raster>()
        val contours = ArrayList<List<LonLat>>()
        for (result in results) {
            rasters += result.rasters
            contours += result.contours
        }
        return Prepared(rasters, contours)
    }

    private fun gridFor(record: ElevationTileRecord, file: File, cell: Skadi.Cell): Skadi.Grid? {
        val key = "${record.name}|${record.bytes}|${file.lastModified()}"
        gridCache[key]?.let { return it }
        val heights = runCatching {
            BufferedInputStream(file.inputStream(), 64 * 1024).use { raw ->
                GZIPInputStream(raw).use { input ->
                    Skadi.sample(input, Skadi.FULL_WIDTH, Skadi.SAMPLE_STEP)
                }
            }
        }.getOrNull() ?: return null
        val grid = Skadi.gridForCell(cell, heights, Skadi.SAMPLE_STEP)
        gridCache[key] = grid
        return grid
    }

    fun attach(style: Style, prepared: Prepared) {
        clear(style)
        // Above the flat base fills so terrain is visible, below optional area
        // fills, water, roads, and labels so they stay crisp on top.
        val below = style.layers.firstOrNull {
            val id = it.id
            id.startsWith("opt-") || id.startsWith("water-fill") || id.startsWith("road-")
        }?.id
        fun insert(layer: org.maplibre.android.style.layers.Layer) {
            if (below != null) style.addLayerBelow(layer, below) else style.addLayer(layer)
        }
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
            insert(layer)
        }
        if (prepared.contours.isNotEmpty()) {
            val features = prepared.contours.map { line ->
                Feature.fromGeometry(LineString.fromLngLats(line.map { point -> Point.fromLngLat(point.lon, point.lat) }))
            }
            style.addSource(GeoJsonSource(PREFIX + "contours", FeatureCollection.fromFeatures(features)))
            insert(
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
