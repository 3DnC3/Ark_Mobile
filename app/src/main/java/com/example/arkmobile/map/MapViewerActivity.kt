package com.example.arkmobile.map

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import com.example.arkmobile.importing.ImportActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MapViewerActivity : AppCompatActivity() {

    private lateinit var mapManager: OfflineMapManager
    private lateinit var tacticalMapView: TacticalMapView
    private var isRedFilterActive = false
    private var rasterReader: MbTilesReader? = null
    private var mbZoom: Int? = null

    @Volatile
    private var loadGeneration = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_map_viewer)

        mapManager = OfflineMapManager(this)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false)

        setupUI()
        applyThemeColors()

        val requested = intent.getStringExtra(EXTRA_MAP_PATH)
        if (requested != null) {
            openLocalMap(File(requested))
        } else {
            loadDefaultOrFirstMap()
        }
    }

    override fun onDestroy() {
        loadGeneration += 1
        val reader = rasterReader
        rasterReader = null
        reader?.close()
        super.onDestroy()
    }

    private fun setupUI() {
        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btn_import_map).setOnClickListener {
            startActivity(ImportActivity.createIntent(this, isRedFilterActive))
        }

        val container = findViewById<FrameLayout>(R.id.map_container)
        tacticalMapView = TacticalMapView(this)
        container.addView(
            tacticalMapView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )

        findViewById<MaterialButton>(R.id.btn_zoom_in).setOnClickListener { zoom(1) }
        findViewById<MaterialButton>(R.id.btn_zoom_out).setOnClickListener { zoom(-1) }
    }

    private fun zoom(direction: Int) {
        val reader = rasterReader
        val current = mbZoom
        if (reader != null && current != null) {
            val next = (current + direction).coerceIn(reader.info.minZoom, reader.info.maxZoom)
            if (next != current) {
                mbZoom = next
                showRaster(reader, next)
            }
            return
        }
        if (direction > 0) tacticalMapView.zoomIn() else tacticalMapView.zoomOut()
    }

    private fun loadDefaultOrFirstMap() {
        val mapFiles = mapManager.getImportedMapFiles()
        if (mapFiles.isEmpty()) {
            showDetails("No map is open. Import MBTiles, GPX, or KML from Import files.")
            return
        }
        openLocalMap(mapFiles[0])
    }

    private fun openLocalMap(file: File) {
        if (!file.isFile) {
            showDetails("Map file was not found: ${file.name}")
            return
        }
        val type = MapFileType.fromExtension(file.extension)
        loadMapFile(
            MapMetadata(
                title = file.nameWithoutExtension,
                fileName = file.name,
                fileType = type,
                sizeBytes = file.length(),
                uri = Uri.fromFile(file),
            ),
        )
    }

    private fun loadMapFile(meta: MapMetadata) {
        findViewById<TextView>(R.id.tv_map_title).text = meta.title
        findViewById<TextView>(R.id.tv_map_subtitle).text =
            "Format: ${meta.fileType.displayName} (${meta.sizeBytes / 1024} KB)"

        when (meta.fileType) {
            MapFileType.MBTILES -> openMbTiles(File(meta.uri.path ?: ""))
            MapFileType.GPX, MapFileType.KML -> openOverlay(meta)
            else -> {
                releaseRaster()
                tacticalMapView.clearOverlay()
                showDetails(
                    "${meta.fileType.displayName} does not have a tested reader yet.\n" +
                        "Tested map formats: MBTiles, GPX, and KML.",
                )
            }
        }
    }

    private fun openMbTiles(file: File) {
        val generation = ++loadGeneration
        tacticalMapView.clearOverlay()
        lifecycleScope.launch {
            val opened = withContext(Dispatchers.IO) { MbTilesReader.open(file) }
            if (generation != loadGeneration) {
                opened.getOrNull()?.close()
                return@launch
            }
            val reader = opened.getOrElse { error ->
                showDetails(error.message ?: "Could not open this MBTiles file.")
                return@launch
            }
            rasterReader?.close()
            rasterReader = reader
            val info = reader.info
            val zoom = (info.centerZoom ?: info.maxZoom).coerceIn(info.minZoom, info.maxZoom)
            mbZoom = zoom
            findViewById<TextView>(R.id.tv_map_title).text = info.name
            if (!info.raster) {
                tacticalMapView.clearRaster()
                showDetails(
                    rasterDetails(info, zoom) +
                        "\n${info.format} tiles are not drawn. The database opened and its metadata is shown.",
                )
                return@launch
            }
            showRaster(reader, zoom)
        }
    }

    private fun showRaster(reader: MbTilesReader, zoom: Int) {
        val generation = loadGeneration
        val info = reader.info
        lifecycleScope.launch {
            val tiles = withContext(Dispatchers.IO) {
                val decoded = reader.loadRasterWindow(zoom)
                if (generation != loadGeneration) {
                    decoded.forEach { recycleQuiet(it.bitmap) }
                    emptyList()
                } else {
                    decoded
                }
            }
            if (generation != loadGeneration) {
                tiles.forEach { recycleQuiet(it.bitmap) }
                return@launch
            }
            tacticalMapView.setRasterTiles(tiles)
            val note = if (tiles.isEmpty()) {
                "\nDatabase opened, but no raster tile at this zoom could be decoded."
            } else {
                "\nShowing ${tiles.size} raster tile(s) at zoom $zoom."
            }
            showDetails(rasterDetails(info, zoom) + note)
        }
    }

    private fun openOverlay(meta: MapMetadata) {
        releaseRaster()
        val file = File(meta.uri.path ?: "")
        lifecycleScope.launch {
            val result = mapManager.loadMapOverlay(file, meta.fileType)
            val overlay = result.getOrElse { error ->
                tacticalMapView.clearOverlay()
                showDetails(error.message ?: "Could not read this map.")
                return@launch
            }
            tacticalMapView.setOverlayData(overlay)
            val bounds = overlay.boundingBox?.let { box ->
                "Lat (${box.minLatitude.format(3)} to ${box.maxLatitude.format(3)}), " +
                    "Lon (${box.minLongitude.format(3)} to ${box.maxLongitude.format(3)})"
            } ?: "N/A"
            val shortened = if (overlay.truncated) {
                "\nThe track was shortened so it would not all be held in memory."
            } else {
                ""
            }
            showDetails(
                "Active File: ${meta.fileName}\nBounds: $bounds\n" +
                    "Waypoints: ${overlay.waypoints.size} | Tracks: ${overlay.tracks.size}$shortened",
            )
        }
    }

    private fun releaseRaster() {
        loadGeneration += 1
        mbZoom = null
        val reader = rasterReader
        rasterReader = null
        reader?.close()
        if (::tacticalMapView.isInitialized) {
            tacticalMapView.clearRaster()
        }
    }

    private fun rasterDetails(info: MbTilesInfo, zoom: Int): String {
        val bounds = info.bounds?.let { box ->
            "Lat ${box.minLatitude.format(3)} to ${box.maxLatitude.format(3)}, " +
                "Lon ${box.minLongitude.format(3)} to ${box.maxLongitude.format(3)}"
        } ?: "Bounds not set"
        return "MBTiles: ${info.name}\nFormat: ${info.format}\n" +
            "Zoom $zoom (${info.minZoom}-${info.maxZoom})\nTiles: ${info.tileCount}\n$bounds"
    }

    private fun showDetails(text: String) {
        findViewById<TextView>(R.id.tv_info_details).text = text
    }

    private fun applyThemeColors() {
        val accentColor = ContextCompat.getColor(this, R.color.amber_accent)
        val bgColor = ContextCompat.getColor(this, R.color.bg_dark)
        val cardBgColor = ContextCompat.getColor(this, R.color.card_bg)
        val cardStrokeColor = ContextCompat.getColor(this, R.color.card_stroke)

        findViewById<LinearLayout>(R.id.root_map_layout).setBackgroundColor(bgColor)

        findViewById<ImageButton>(R.id.btn_back).imageTintList = ColorStateList.valueOf(accentColor)
        findViewById<TextView>(R.id.tv_map_title).setTextColor(accentColor)

        val btnImportMap = findViewById<MaterialButton>(R.id.btn_import_map)
        btnImportMap.setTextColor(accentColor)
        btnImportMap.strokeColor = ColorStateList.valueOf(accentColor)

        val cardMapInfo = findViewById<MaterialCardView>(R.id.card_map_info)
        cardMapInfo.setCardBackgroundColor(cardBgColor)
        cardMapInfo.strokeColor = cardStrokeColor

        ScreenDisplay.apply(window, SettingsManager(this), isRedFilterActive, bgColor)
    }

    private fun Double.format(digits: Int): String = String.format("%.${digits}f", this)

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"
        private const val EXTRA_MAP_PATH = "extra_map_path"

        fun createIntent(context: Context, isRedFilterActive: Boolean, mapPath: String? = null): Intent {
            return Intent(context, MapViewerActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
                if (mapPath != null) putExtra(EXTRA_MAP_PATH, mapPath)
            }
        }

        private fun recycleQuiet(bitmap: Bitmap) {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }
}
