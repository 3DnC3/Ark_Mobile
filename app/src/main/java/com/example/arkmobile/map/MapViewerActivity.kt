package com.example.arkmobile.map

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.database.sqlite.SQLiteDatabase
import android.widget.Toast
import com.example.arkmobile.AiChatActivity
import com.example.arkmobile.document.extractors.EpubBookParser
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.ContextThemeWrapper
import android.view.Surface
import android.view.View
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.toColorInt
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import com.example.arkmobile.library.LibraryDownloadService
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MapViewerActivity : AppCompatActivity() {

    private lateinit var mapManager: OfflineMapManager
    private lateinit var memoryRepository: MapMemoryRepository
    private var isRedFilterActive = false
    private var openMapFile: File? = null
    private var regions: List<MapRegion> = emptyList()
    private val styleLayers = listOf(
        MapLayer.STREETS to ProtomapsStyle.STREETS,
        MapLayer.TRAILS to ProtomapsStyle.TRAILS,
        MapLayer.RAILROAD to ProtomapsStyle.RAIL,
        MapLayer.WATERWAYS to ProtomapsStyle.WATER,
        MapLayer.BUILDINGS to ProtomapsStyle.BUILDINGS,
        MapLayer.NAMES to ProtomapsStyle.NAMES,
    )
    private val visibleLayers = styleLayers.asSequence().map { (layer, _) -> layer }.toMutableSet()
    private val regionOrder = compareByDescending<MapRegion> { it.poc }
        .thenBy { region ->
            when (region.kind) {
                "state" -> 0
                "district" -> 1
                else -> 2
            }
        }
        .thenBy { it.name }
    private var gpsListener: LocationListener? = null
    private var gpsUse = 0
    private var gpsWait = GpsWait.NONE
    private var gpsRespectPan = false
    private var gpsAnnounce = true
    private var centerOnNextFix = false
    private var openingPlaced = false
    private var userMovedMap = false
    private var popupPin: MapMemoryPin? = null
    private var measuring = false
    private var returnMeasureMode = false
    private var measureMetric = true
    private var measureStart: LatLng? = null
    private var measureEnd: LatLng? = null
    private var headingWanted = false
    private var headingListening = false
    private var lastAzimuth = 0f
    private var headingLat = Double.NaN
    private var headingLon = Double.NaN
    private val sensorManager by lazy { getSystemService(SensorManager::class.java) }
    private val mapHeading by lazy {
        MapHeading(
            sensorManager,
            { displayRotation() },
        ) { degrees ->
            lastAzimuth = degrees
            if (headingWanted) {
                findViewById<View>(R.id.map_heading_arrow).visibility = View.VISIBLE
                positionHeadingArrow()
            }
        }
    }
    private var mapView: MapView? = null
    private var maplibreMap: MapLibreMap? = null
    private var pendingArchive: File? = null
    private var downloadSeen = 0L
    private var archiveLat = 39.8
    private var archiveLon = -98.6
    private var archiveZoom = 3.5

    private val locationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val centering = centerOnNextFix
        centerOnNextFix = false
        if (!granted) {
            if (centering) centerOnMiddle(getString(R.string.map_start_middle))
            else showDetails(getString(R.string.map_gps_permission))
            return@registerForActivityResult
        }
        if (centering) requestGpsCenter(respectPan = true) else captureGpsPin()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_map_viewer)

        mapManager = OfflineMapManager(this)
        memoryRepository = MapMemoryRepository(applicationContext)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false)
        returnMeasureMode = intent.getBooleanExtra(EXTRA_RETURN_MEASURE, false)

        setupUI(savedInstanceState)
        if (returnMeasureMode) openMeasure()
        applyThemeColors()
        reloadPins()
        loadRegions()
        lifecycleScope.launch {
            ProtomapsDownloads.state.collect { update ->
                when (update) {
                    ProtomapsDownloadState.Idle -> Unit
                    is ProtomapsDownloadState.Running -> showDownloadProgress(update)
                    is ProtomapsDownloadState.Ready -> onDownloadReady(update)
                    is ProtomapsDownloadState.Failed -> onDownloadFailed(update)
                }
            }
        }

        val requested = intent.getStringExtra(EXTRA_MAP_PATH)
        if (requested != null) {
            openLocalMap(File(requested))
        } else {
            loadDefaultOrFirstMap()
        }
    }

    override fun onStart() {
        super.onStart()
        mapView?.onStart()
    }

    override fun onResume() {
        super.onResume()
        mapView?.onResume()
        if (headingWanted) syncHeadingListener()
    }

    override fun onPause() {
        if (headingListening) {
            mapHeading.stop()
            headingListening = false
        }
        mapView?.onPause()
        super.onPause()
    }

    override fun onStop() {
        stopGpsUpdates()
        mapView?.onStop()
        super.onStop()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapView?.onLowMemory()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView?.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        stopGpsUpdates()
        mapView?.onDestroy()
        mapView = null
        if (::memoryRepository.isInitialized) memoryRepository.close()
        super.onDestroy()
    }

    private fun setupUI(savedInstanceState: Bundle?) {
        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btn_import_map).setOnClickListener { showDownloadDialog() }

        MapLibre.getInstance(this)
        val options = MapLibreMapOptions.createFromAttributes(this)
            .textureMode(true)
            .compassEnabled(false)
            .logoEnabled(false)
            .attributionEnabled(false)
            .foregroundLoadColor(0xFF1C1A17.toInt())
        val map = MapView(this, options)
        val mapContainer = findViewById<FrameLayout>(R.id.map_container)
        mapContainer.addView(
            map,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        findViewById<View>(R.id.map_compass).bringToFront()
        findViewById<View>(R.id.root_map_layout).addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (headingWanted) placeCompass()
        }
        map.onCreate(savedInstanceState)
        mapView = map
        map.getMapAsync { ready -> onMapReady(ready) }

        findViewById<MaterialButton>(R.id.btn_zoom_in).setOnClickListener { zoom(1) }
        findViewById<MaterialButton>(R.id.btn_zoom_out).setOnClickListener { zoom(-1) }
        findViewById<MaterialButton>(R.id.btn_map_locate).setOnClickListener { onLocate() }
        findViewById<ImageButton>(R.id.btn_map_tools).setOnClickListener { toggleMapTools() }
        findViewById<MaterialButton>(R.id.btn_map_layers).setOnClickListener {
            closeMapTools()
            showLayerDialog()
        }
        findViewById<MaterialButton>(R.id.btn_map_memory).setOnClickListener {
            closeMapTools()
            showMemoryDialog()
        }
        findViewById<MaterialButton>(R.id.btn_map_gps).setOnClickListener {
            closeMapTools()
            onGpsPin()
        }
        findViewById<MaterialButton>(R.id.btn_map_remove).setOnClickListener {
            closeMapTools()
            confirmRemoveMap()
        }
        findViewById<MaterialButton>(R.id.btn_map_heading).setOnClickListener {
            closeMapTools()
            setHeadingWanted(!headingWanted)
        }
        findViewById<MaterialButton>(R.id.btn_map_measure).setOnClickListener {
            closeMapTools()
            openMeasure()
        }
        findViewById<MaterialButton>(R.id.btn_map_ask).setOnClickListener {
            closeMapTools()
            askAboutMap()
        }
        findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.switch_measure_units)
            .setOnCheckedChangeListener { _, standard ->
                measureMetric = !standard
                refreshMeasureReadout()
            }
        styleMeasureUnits()
        findViewById<ImageButton>(R.id.btn_measure_close).setOnClickListener { closeMeasure() }
        findViewById<MaterialButton>(R.id.btn_pin_popup_edit).setOnClickListener {
            val pin = popupPin ?: return@setOnClickListener
            hidePinPopup()
            showPinEditor(pin, pin.latitude, pin.longitude, pin.source, pin.accuracyMeters, focusNotes = true)
        }
        updateRemoveButton()
    }

    /** Ask Ark about this map: PMTiles header bounds/center (or MBTiles metadata) as the excerpt. */
    private fun askAboutMap() {
        val file = openMapFile ?: return
        lifecycleScope.launch {
            val excerpt = withContext(Dispatchers.IO) {
                runCatching {
                    val region = regions.firstOrNull { it.fileName == file.name }
                    val header = region?.let { "${it.name} (${it.kind})\n" }.orEmpty()
                    val body = when (file.extension.lowercase()) {
                        "mbtiles" -> SQLiteDatabase.openDatabase(
                            file.path, null, SQLiteDatabase.OPEN_READONLY,
                        ).use { db ->
                            val lines = mutableListOf<String>()
                            db.rawQuery("SELECT name, value FROM metadata", null).use { cursor ->
                                while (cursor.moveToNext()) {
                                    lines += "${cursor.getString(0)}: ${cursor.getString(1)}"
                                }
                            }
                            lines.joinToString("\n")
                        }
                        "gpx", "kml" -> EpubBookParser.stripHtml(
                            file.readText(Charsets.UTF_8).take(200_000),
                        )
                        else -> runCatching {
                            // PMTiles archive: summarize its header (bounds/center/zooms).
                            file.inputStream().use { input ->
                                val bytes = ByteArray(PmTiles.HEADER_BYTES)
                                val read = input.read(bytes)
                                if (read < PmTiles.HEADER_BYTES) error("short header")
                                val h = PmTiles.readHeader(bytes)
                                listOf(
                                    "Bounds: %.4f to %.4f latitude, %.4f to %.4f longitude".format(
                                        java.util.Locale.US, h.minLat, h.maxLat, h.minLon, h.maxLon,
                                    ),
                                    "Center: %.4f, %.4f (zoom %d)".format(
                                        java.util.Locale.US, h.centerLat, h.centerLon, h.centerZoom,
                                    ),
                                    "Zoom range: %d to %d".format(
                                        java.util.Locale.US, h.minZoom, h.maxZoom,
                                    ),
                                    "Addressed tiles: %d".format(java.util.Locale.US, h.addressedTiles),
                                ).joinToString("\n")
                            }
                        }.getOrDefault("")
                    }
                    (header + body).take(4000).takeIf { it.isNotBlank() }
                }.getOrNull()
            }
            if (isDestroyed) return@launch
            if (excerpt.isNullOrBlank()) {
                Toast.makeText(this@MapViewerActivity, getString(R.string.library_zim_empty_article), Toast.LENGTH_LONG).show()
                return@launch
            }
            startActivity(
                AiChatActivity.createIntent(
                    this@MapViewerActivity,
                    isRedFilterActive,
                    zimExcerpt = excerpt,
                    zimSource = file.name,
                ),
            )
        }
    }

    private fun onMapReady(ready: MapLibreMap) {
        maplibreMap = ready
        ready.uiSettings.isCompassEnabled = false
        ready.uiSettings.isLogoEnabled = false
        ready.uiSettings.isAttributionEnabled = false
        ready.addOnCameraMoveStartedListener { reason ->
            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                userMovedMap = true
            }
            hidePinPopup()
            closeMapTools()
        }
        ready.addOnCameraMoveListener { positionHeadingArrow() }
        ready.addOnMapClickListener { latLng ->
            closeMapTools()
            if (measuring) {
                hidePinPopup()
                placeMeasurePoint(latLng)
                return@addOnMapClickListener true
            }
            val pin = pinAt(ready, latLng)
            if (pin != null) {
                showPinPopup(pin)
            } else {
                hidePinPopup()
                showDetails(getString(R.string.map_tap_coordinates, latLng.latitude, latLng.longitude))
                showPinEditor(
                    existing = null,
                    latitude = latLng.latitude,
                    longitude = latLng.longitude,
                    source = MapMemoryPin.SOURCE_MAP_TAP,
                    accuracy = null,
                )
            }
            true
        }
        val archive = pendingArchive
        if ((archive != null) && (archive.isFile)) applyArchive(ready, archive) else applyEmpty(ready)
    }

    private fun zoom(direction: Int) {
        val map = maplibreMap ?: return
        val update = if (direction > 0) CameraUpdateFactory.zoomIn() else CameraUpdateFactory.zoomOut()
        map.animateCamera(update)
    }

    private fun centerCamera(latitude: Double, longitude: Double, zoom: Double?) {
        val map = maplibreMap ?: return
        val update = if (zoom == null) {
            CameraUpdateFactory.newLatLng(LatLng(latitude, longitude))
        } else {
            CameraUpdateFactory.newLatLngZoom(LatLng(latitude, longitude), zoom)
        }
        map.animateCamera(update)
    }

    private fun applyEmpty(map: MapLibreMap) {
        map.setStyle(Style.Builder().fromJson(ProtomapsStyle.empty())) {
            reloadPins()
            reloadMeasure()
            finishOpeningPlacement()
        }
    }

    private fun applyArchive(map: MapLibreMap, file: File) {
        rememberCenter(file)
        findViewById<TextView>(R.id.tv_map_title).text = file.nameWithoutExtension
        findViewById<TextView>(R.id.tv_map_subtitle).text = getString(R.string.map_credit)
        map.setStyle(Style.Builder().fromJson(ProtomapsStyle.forFile(file))) {
            reloadPins()
            reloadMeasure()
            applyLayerVisibility()
            finishOpeningPlacement()
        }
    }

    private fun rememberCenter(file: File) {
        val header = runCatching {
            file.inputStream().use { input ->
                val bytes = ByteArray(PmTiles.HEADER_BYTES)
                val read = input.read(bytes)
                if (read < PmTiles.HEADER_BYTES) error("short header")
                PmTiles.readHeader(bytes)
            }
        }.getOrNull() ?: return
        archiveLat = header.centerLat
        archiveLon = header.centerLon
        archiveZoom = header.centerZoom.toDouble().coerceIn(3.0, 12.0)
    }

    private fun applyLayerVisibility() {
        val style = maplibreMap?.style ?: return
        for ((layer, ids) in styleLayers) {
            val shown = if (layer in visibleLayers) Property.VISIBLE else Property.NONE
            for (id in ids) {
                style.getLayer(id)?.setProperties(PropertyFactory.visibility(shown))
            }
        }
    }

    private fun openPmtiles(file: File) {
        openingPlaced = false
        userMovedMap = false
        openMapFile = file
        pendingArchive = file
        updateRemoveButton()
        rememberCenter(file)
        val map = maplibreMap
        map?.let { applyArchive(it, file) }
    }

    private fun showDownloadDialog() {
        showRegionList(R.string.map_download_title) { region ->
            onDownloadRegion(region)
        }
    }

    private fun onDownloadRegion(region: MapRegion) {
        val file = runCatching { ProtomapsFiles.destination(this, region.id) }.getOrNull()
        if (file != null && file.isFile && file.length() > PmTiles.HEADER_BYTES) {
            openPmtiles(file)
            showDetails(getString(R.string.map_download_saved, region.name))
            return
        }
        if (ProtomapsDownloads.state.value is ProtomapsDownloadState.Running) {
            showDetails(getString(R.string.map_download_running))
            return
        }
        val resumableBytes = file?.let { ProtomapsTransfer.resumableWritten(it) } ?: 0L
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(region.name)
            .setMessage(
                if (resumableBytes > 0L) {
                    getString(
                        R.string.map_download_resume_confirm, region.name,
                        LibraryDownloadService.formatBytes(resumableBytes),
                    )
                } else {
                    getString(R.string.map_download_confirm, region.name)
                },
            )
            .setPositiveButton(R.string.map_region_download) { _, _ ->
                ProtomapsDownloadService.start(this, region)
                showDetails(getString(R.string.map_region_download_started, region.name))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { styleDialog(dialog) }
        dialog.show()
    }

    private fun showDownloadProgress(update: ProtomapsDownloadState.Running) {
        val text = if (update.total > 0L) {
            getString(
                R.string.map_download_progress_bytes,
                update.name,
                update.stage,
                LibraryDownloadService.formatBytes(update.written),
                LibraryDownloadService.formatBytes(update.total),
            )
        } else {
            getString(R.string.map_download_progress, update.name, update.stage)
        }
        showDetails(text)
    }

    private fun onDownloadReady(update: ProtomapsDownloadState.Ready) {
        if (update.token == downloadSeen) return
        downloadSeen = update.token
        openPmtiles(update.file)
        showDetails(getString(R.string.map_download_ready, update.file.nameWithoutExtension))
    }

    private fun onDownloadFailed(update: ProtomapsDownloadState.Failed) {
        if (update.token == downloadSeen) return
        downloadSeen = update.token
        showDetails(getString(R.string.map_download_failed, update.message))
    }

    private fun loadDefaultOrFirstMap() {
        lifecycleScope.launch {
            val chosen = withContext(Dispatchers.IO) {
                mapManager.getImportedMapFiles()
                    .asSequence()
                    .filter { it.extension.equals("pmtiles", ignoreCase = true) && it.name.startsWith("protomaps-") }
                    .maxByOrNull { it.lastModified() }
            }
            if (chosen == null) {
                showDetails(getString(R.string.map_empty_hint))
                return@launch
            }
            openPmtiles(chosen)
        }
    }

    private fun openLocalMap(file: File) {
        if (!file.isFile) {
            showDetails("Map file was not found: ${file.name}")
            finishOpeningPlacement()
            return
        }
        if (file.extension.equals("pmtiles", ignoreCase = true)) {
            openPmtiles(file)
            return
        }
        showDetails(getString(R.string.map_need_protomaps))
        finishOpeningPlacement()
    }

    private fun showDetails(text: String) {
        findViewById<TextView>(R.id.tv_info_details).text = text
    }

    private fun applyThemeColors() {
        val accentColor = ContextCompat.getColor(this, R.color.amber_accent)
        val bgColor = ContextCompat.getColor(this, R.color.bg_dark)
        val cardBgColor = ContextCompat.getColor(this, R.color.card_bg)
        val cardStrokeColor = ContextCompat.getColor(this, R.color.card_stroke)

        findViewById<View>(R.id.root_map_layout).setBackgroundColor(bgColor)

        findViewById<ImageButton>(R.id.btn_back).imageTintList = ColorStateList.valueOf(accentColor)
        findViewById<ImageButton>(R.id.btn_map_tools).imageTintList = ColorStateList.valueOf(accentColor)
        findViewById<ImageButton>(R.id.btn_measure_close).imageTintList = ColorStateList.valueOf(accentColor)
        styleMeasureUnits()
        findViewById<TextView>(R.id.tv_map_title).setTextColor(accentColor)

        val btnImportMap = findViewById<MaterialButton>(R.id.btn_import_map)
        btnImportMap.setTextColor(accentColor)
        btnImportMap.strokeColor = ColorStateList.valueOf(accentColor)
        val controlIds = intArrayOf(
            R.id.btn_zoom_in,
            R.id.btn_zoom_out,
            R.id.btn_map_locate,
            R.id.btn_map_layers,
            R.id.btn_map_memory,
            R.id.btn_map_gps,
            R.id.btn_map_remove,
            R.id.btn_map_heading,
            R.id.btn_map_measure,
            R.id.btn_map_ask,
            R.id.btn_pin_popup_edit,
        )
        for (id in controlIds) {
            val button = findViewById<MaterialButton>(id)
            button.setTextColor(accentColor)
            button.strokeColor = ColorStateList.valueOf(accentColor)
        }

        val cardMapInfo = findViewById<MaterialCardView>(R.id.card_map_info)
        cardMapInfo.setCardBackgroundColor(cardBgColor)
        cardMapInfo.strokeColor = cardStrokeColor
        val cardPinPopup = findViewById<MaterialCardView>(R.id.card_pin_popup)
        cardPinPopup.setCardBackgroundColor(cardBgColor)
        cardPinPopup.strokeColor = cardStrokeColor

        ScreenDisplay.apply(window, SettingsManager(this), isRedFilterActive, bgColor)
    }

    private fun loadRegions() {
        lifecycleScope.launch {
            regions = withContext(Dispatchers.IO) {
                runCatching { MapRegionCatalog.load(this@MapViewerActivity) }.getOrDefault(emptyList())
            }
        }
    }

    private fun reloadPins() {
        if (!::memoryRepository.isInitialized) return
        val style = maplibreMap?.style ?: return
        val features = memoryRepository.getAllPins().map { pin ->
            Feature.fromGeometry(Point.fromLngLat(pin.longitude, pin.latitude)).apply {
                addStringProperty("pinId", pin.id)
            }
        }
        val collection = FeatureCollection.fromFeatures(features)
        val existing = style.getSource("memory-pins") as? GeoJsonSource
        if (existing == null) {
            if (style.getImage(PIN_IMAGE) == null) style.addImage(PIN_IMAGE, pinBitmap())
            style.addSource(GeoJsonSource("memory-pins", collection))
            style.addLayer(
                SymbolLayer("memory-pins-layer", "memory-pins").withProperties(
                    PropertyFactory.iconImage(PIN_IMAGE),
                    PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                    PropertyFactory.iconAllowOverlap(true),
                    PropertyFactory.iconIgnorePlacement(true),
                    PropertyFactory.iconSize(
                        Expression.interpolate(
                            Expression.exponential(2.0),
                            Expression.zoom(),
                            Expression.stop(8, 0.55),
                            Expression.stop(14, 1.4),
                            Expression.stop(18, 4.0),
                        ),
                    ),
                ),
            )
        } else {
            existing.setGeoJson(collection)
        }
    }

    private fun openMeasure() {
        measuring = true
        measureStart = null
        measureEnd = null
        findViewById<View>(R.id.map_measure_bar).visibility = View.VISIBLE
        refreshMeasureReadout()
        reloadMeasure()
    }

    private fun closeMeasure() {
        if (returnMeasureMode) {
            val start = measureStart
            val end = measureEnd
            if (start != null && end != null) {
                setResult(
                    RESULT_OK,
                    Intent().putExtra(EXTRA_MEASURE_METRES, distanceMeters(start, end)),
                )
            }
            finish()
            return
        }
        measuring = false
        measureStart = null
        measureEnd = null
        findViewById<View>(R.id.map_measure_bar).visibility = View.GONE
        reloadMeasure()
    }

    private fun placeMeasurePoint(latLng: LatLng) {
        if (measureStart == null || measureEnd != null) {
            measureStart = latLng
            measureEnd = null
        } else {
            measureEnd = latLng
        }
        refreshMeasureReadout()
        reloadMeasure()
    }

    private fun refreshMeasureReadout() {
        val label = findViewById<TextView>(R.id.tv_measure_distance)
        val end = measureEnd
        val start = measureStart
        label.text = when {
            start == null -> getString(R.string.map_measure_first)
            end == null -> getString(R.string.map_measure_second)
            else -> formatDistance(distanceMeters(start, end))
        }
        styleMeasureUnits()
    }

    private fun styleMeasureUnits() {
        val accent = ContextCompat.getColor(this, R.color.amber_accent)
        val idle = ContextCompat.getColor(this, R.color.text_secondary)
        val km = findViewById<TextView>(R.id.tv_measure_km)
        val mi = findViewById<TextView>(R.id.tv_measure_mi)
        km.setTextColor(if (measureMetric) accent else idle)
        mi.setTextColor(if (measureMetric) idle else accent)
        km.setTypeface(null, if (measureMetric) Typeface.BOLD else Typeface.NORMAL)
        mi.setTypeface(null, if (measureMetric) Typeface.NORMAL else Typeface.BOLD)
    }

    private fun distanceMeters(start: LatLng, end: LatLng): Double {
        val lat1 = Math.toRadians(start.latitude)
        val lat2 = Math.toRadians(end.latitude)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(end.longitude - start.longitude)
        val h = sin(dLat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dLon / 2).pow(2)
        return 2 * 6_371_000.0 * asin(sqrt(h))
    }

    private fun formatDistance(meters: Double): String {
        return if (measureMetric) {
            if (meters < 1000.0) getString(R.string.map_measure_meters, meters)
            else getString(R.string.map_measure_km, meters / 1000.0)
        } else {
            val feet = meters * 3.280839895
            if (feet < 1000.0) getString(R.string.map_measure_feet, feet)
            else getString(R.string.map_measure_miles, meters / 1609.344)
        }
    }

    private fun reloadMeasure() {
        val style = maplibreMap?.style ?: return
        val start = measureStart
        val end = measureEnd
        val points = listOfNotNull(start, end).map { spot ->
            Feature.fromGeometry(Point.fromLngLat(spot.longitude, spot.latitude))
        }
        val line = if (start != null && end != null) {
            Feature.fromGeometry(
                LineString.fromLngLats(
                    listOf(
                        Point.fromLngLat(start.longitude, start.latitude),
                        Point.fromLngLat(end.longitude, end.latitude),
                    ),
                ),
            )
        } else {
            null
        }
        val lineCollection = FeatureCollection.fromFeatures(listOfNotNull(line))
        val pointCollection = FeatureCollection.fromFeatures(points)
        val lineSource = style.getSource("measure-line") as? GeoJsonSource
        if (lineSource == null) {
            style.addSource(GeoJsonSource("measure-line", lineCollection))
            style.addSource(GeoJsonSource("measure-points", pointCollection))
            style.addLayer(
                LineLayer("measure-line-layer", "measure-line").withProperties(
                    PropertyFactory.lineColor("#E6A15C"),
                    PropertyFactory.lineWidth(3.5f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                ),
            )
            style.addLayer(
                CircleLayer("measure-points-layer", "measure-points").withProperties(
                    PropertyFactory.circleRadius(5f),
                    PropertyFactory.circleColor("#E6A15C"),
                    PropertyFactory.circleStrokeWidth(2f),
                    PropertyFactory.circleStrokeColor("#1A1208"),
                ),
            )
        } else {
            lineSource.setGeoJson(lineCollection)
            (style.getSource("measure-points") as? GeoJsonSource)?.setGeoJson(pointCollection)
        }
    }

    private fun pinBitmap(): Bitmap {
        val density = resources.displayMetrics.density
        val width = (28 * density).toInt().coerceAtLeast(28)
        val height = (46 * density).toInt().coerceAtLeast(46)
        val bitmap = createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val stem = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#B71C1C".toColorInt()
            strokeWidth = 2.5f * density
            strokeCap = Paint.Cap.ROUND
        }
        val head = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#E53935".toColorInt()
            style = Paint.Style.FILL
        }
        val cx = width / 2f
        val headY = 10f * density
        val headRadius = 8f * density
        canvas.drawLine(cx, headY + headRadius * 0.4f, cx, height - density, stem)
        canvas.drawCircle(cx, headY, headRadius, head)
        return bitmap
    }

    private fun toggleMapTools() {
        val menu = findViewById<View>(R.id.map_tool_menu)
        menu.isVisible = !menu.isVisible
    }

    private fun closeMapTools() {
        findViewById<View>(R.id.map_tool_menu).visibility = View.GONE
    }

    private fun setHeadingWanted(wanted: Boolean) {
        headingWanted = wanted
        val button = findViewById<MaterialButton>(R.id.btn_map_heading)
        button.strokeWidth = if (wanted) (2 * resources.displayMetrics.density).toInt() else (1 * resources.displayMetrics.density).toInt()
        syncHeadingListener()
    }

    private fun syncHeadingListener() {
        val arrow = findViewById<View>(R.id.map_heading_arrow)
        val compass = findViewById<View>(R.id.map_compass)
        if (!headingWanted) {
            arrow.visibility = View.GONE
            compass.visibility = View.INVISIBLE
            if (headingListening) {
                mapHeading.stop()
                headingListening = false
            }
            return
        }
        if (!headingListening) {
            headingReference()
            headingListening = mapHeading.start()
            if (!headingListening) {
                headingWanted = false
                arrow.visibility = View.GONE
                compass.visibility = View.INVISIBLE
                showDetails(getString(R.string.map_heading_unavailable))
                return
            }
        }
        compass.visibility = View.VISIBLE
        compass.bringToFront()
        placeCompass()
        positionHeadingArrow()
    }

    private fun placeCompass() {
        val compass = findViewById<View>(R.id.map_compass)
        compass.invalidate()
    }

    private fun displayRotation(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return display?.rotation ?: Surface.ROTATION_0
        }
        @Suppress("DEPRECATION")
        return windowManager.defaultDisplay.rotation
    }

    private fun headingReference() {
        if (!headingLat.isNaN() && !headingLon.isNaN()) {
            mapHeading.setLocation(headingLat, headingLon)
            return
        }
        val target = maplibreMap?.cameraPosition?.target ?: return
        mapHeading.setLocation(target.latitude, target.longitude)
    }

    private fun noteHeadingFix(latitude: Double, longitude: Double) {
        headingLat = latitude
        headingLon = longitude
        if (headingListening) mapHeading.setLocation(latitude, longitude)
    }

    private fun positionHeadingArrow() {
        if (!headingWanted) return
        val bearing = maplibreMap?.cameraPosition?.bearing?.toFloat() ?: 0f
        findViewById<View>(R.id.map_heading_arrow).rotation = lastAzimuth - bearing
        // Bearing is degrees clockwise from north at the top of the screen.
        findViewById<View>(R.id.map_compass).rotation = -bearing
    }

    private fun updateRemoveButton() {
        val file = openMapFile
        findViewById<MaterialButton>(R.id.btn_map_remove).isEnabled =
            file != null && mapManager.canDeleteImportedMap(file)
    }

    private fun showLayerDialog() {
        val themed = ContextThemeWrapper(this, R.style.ThemeOverlay_Ark_DisplayDialog)
        val ink = ContextCompat.getColor(this, R.color.text_primary)
        val accent = ContextCompat.getColor(this, R.color.amber_accent)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        column.addView(
            TextView(themed).apply {
                text = getString(R.string.map_layer_note)
                setTextColor(ink)
                textSize = 14f
                setPadding(0, 0, 0, pad / 2)
            },
        )
        for ((layer, _) in styleLayers) {
            column.addView(CheckBox(themed).apply {
                text = getString(layer.labelRes)
                isChecked = layer in visibleLayers
                setTextColor(ink)
                buttonTintList = ColorStateList.valueOf(accent)
                setOnCheckedChangeListener { _, isChecked ->
                    if (isChecked) visibleLayers += layer else visibleLayers -= layer
                    applyLayerVisibility()
                }
            })
        }
        val scroll = ScrollView(themed).apply { addView(column) }
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.map_layers_title)
            .setView(scroll)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        dialog.setOnShowListener { styleDialog(dialog) }
        dialog.show()
    }

    private fun showMemoryDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_map_list, null)
        val search = view.findViewById<EditText>(R.id.edit_map_search)
        val list = view.findViewById<ListView>(R.id.list_map_rows)
        val empty = view.findViewById<TextView>(R.id.tv_map_list_empty)
        search.hint = getString(R.string.map_search_hint)
        var pins = memoryRepository.getAllPins()
        fun render(query: String) {
            pins = memoryRepository.searchPins(query)
            list.adapter = ArrayAdapter(this, R.layout.item_map_line, android.R.id.text1, pins.map(::pinLine))
            val nothing = pins.isEmpty()
            empty.visibility = if (nothing) View.VISIBLE else View.GONE
            empty.text = getString(R.string.map_memory_empty)
            list.visibility = if (nothing) View.GONE else View.VISIBLE
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                render(s?.toString().orEmpty())
            }
        })
        render("")
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.map_memory_title)
            .setView(view)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        list.setOnItemClickListener { _, _, position, _ ->
            val pin = pins.getOrNull(position) ?: return@setOnItemClickListener
            dialog.dismiss()
            showPinActions(pin)
        }
        dialog.setOnShowListener { styleDialog(dialog) }
        dialog.show()
    }

    private fun showPinActions(pin: MapMemoryPin) {
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(pin.title)
            .setMessage(pinMessage(pin))
            .setPositiveButton(R.string.map_pin_center) { _, _ ->
                centerCamera(pin.latitude, pin.longitude, 14.0)
            }
            .setNeutralButton(R.string.map_pin_edit) { _, _ ->
                showPinEditor(pin, pin.latitude, pin.longitude, pin.source, pin.accuracyMeters)
            }
            .setNegativeButton(R.string.map_pin_delete) { _, _ -> confirmDeletePin(pin) }
            .create()
        dialog.setOnShowListener { styleDialog(dialog) }
        dialog.show()
    }

    private fun pinAt(map: MapLibreMap, latLng: LatLng): MapMemoryPin? {
        if (map.style?.getLayer("memory-pins-layer") == null) return null
        val screen = map.projection.toScreenLocation(latLng)
        val pad = 16f * resources.displayMetrics.density
        val hits = map.queryRenderedFeatures(
            RectF(screen.x - pad, screen.y - pad, screen.x + pad, screen.y + pad),
            "memory-pins-layer",
        )
        val id = hits.firstOrNull()?.getStringProperty("pinId").orEmpty()
        if (id.isEmpty()) return null
        return memoryRepository.getPinById(id)
    }

    private fun showPinPopup(pin: MapMemoryPin) {
        popupPin = pin
        findViewById<TextView>(R.id.tv_pin_popup_title).text = pin.title
        findViewById<TextView>(R.id.tv_pin_popup_notes).text =
            pin.notes.ifBlank { getString(R.string.map_pin_notes_empty) }
        val card = findViewById<View>(R.id.card_pin_popup)
        card.visibility = View.VISIBLE
        card.post { placePinPopup(pin) }
    }

    private fun hidePinPopup() {
        popupPin = null
        findViewById<View>(R.id.card_pin_popup).visibility = View.GONE
    }

    private fun placePinPopup(pin: MapMemoryPin) {
        val map = maplibreMap ?: return
        val card = findViewById<View>(R.id.card_pin_popup)
        if (card.visibility != View.VISIBLE || card.width == 0) return
        val screen = map.projection.toScreenLocation(LatLng(pin.latitude, pin.longitude))
        val parent = card.parent as View
        val gap = 8f * resources.displayMetrics.density
        var x = screen.x - card.width / 2f
        var y = screen.y - card.height - 36f * resources.displayMetrics.density
        x = x.coerceIn(gap, (parent.width - card.width - gap).coerceAtLeast(gap))
        y = y.coerceIn(gap, (parent.height - card.height - gap).coerceAtLeast(gap))
        card.x = x
        card.y = y
    }

    private fun showPinEditor(
        existing: MapMemoryPin?,
        latitude: Double,
        longitude: Double,
        source: String,
        accuracy: Float?,
        focusNotes: Boolean = false,
    ) {
        val view = layoutInflater.inflate(R.layout.dialog_map_pin, null)
        val coords = view.findViewById<TextView>(R.id.tv_pin_coords)
        val title = view.findViewById<EditText>(R.id.edit_pin_title)
        val notes = view.findViewById<EditText>(R.id.edit_pin_notes)
        coords.text = formatPinCoords(latitude, longitude, accuracy)
        title.setText(existing?.title.orEmpty())
        notes.setText(existing?.notes.orEmpty())
        if (focusNotes) notes.requestFocus()
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(if (existing == null) R.string.map_pin_new else R.string.map_pin_edit)
            .setView(view)
            .setPositiveButton(R.string.map_pin_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            styleDialog(dialog)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = title.text.toString().trim()
                if (name.isEmpty()) {
                    title.error = getString(R.string.map_pin_title_required)
                    return@setOnClickListener
                }
                val saved = if (existing == null) {
                    memoryRepository.insertPin(
                        latitude = latitude,
                        longitude = longitude,
                        title = name,
                        notes = notes.text.toString(),
                        source = source,
                        accuracyMeters = accuracy,
                        regionId = regionIdFor(latitude, longitude),
                    )
                } else {
                    val updated = existing.copy(
                        title = name,
                        notes = notes.text.toString().trim(),
                    )
                    memoryRepository.savePin(updated)
                    updated
                }
                reloadPins()
                showDetails(getString(R.string.map_pin_saved, saved.title, saved.latitude, saved.longitude))
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun confirmDeletePin(pin: MapMemoryPin) {
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.map_delete_pin_title)
            .setMessage(getString(R.string.map_delete_pin_message, pin.title))
            .setPositiveButton(R.string.map_pin_delete) { _, _ ->
                if (memoryRepository.deletePin(pin.id)) {
                    if (popupPin?.id == pin.id) hidePinPopup()
                    reloadPins()
                    showDetails(getString(R.string.map_pin_deleted, pin.title))
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { styleDialog(dialog) }
        dialog.show()
    }

    private fun confirmRemoveMap() {
        val file = openMapFile ?: return
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.map_remove_title)
            .setMessage(R.string.map_remove_message)
            .setPositiveButton(R.string.map_remove_confirm) { _, _ ->
                if (!mapManager.deleteImportedMap(file)) {
                    showDetails(getString(R.string.map_remove_failed))
                    return@setPositiveButton
                }
                openMapFile = null
                pendingArchive = null
                maplibreMap?.let { applyEmpty(it) }
                reloadPins()
                updateRemoveButton()
                showDetails(getString(R.string.map_remove_kept_pins))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { styleDialog(dialog) }
        dialog.show()
    }

    private fun onGpsPin() {
        centerOnNextFix = false
        if (!hasLocationPermission()) {
            locationPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            return
        }
        captureGpsPin()
    }

    private fun onLocate() {
        userMovedMap = false
        if (!gpsProviderOn()) {
            centerOnMiddle(getString(R.string.map_start_middle))
            return
        }
        if (!hasLocationPermission()) {
            centerOnNextFix = true
            locationPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            return
        }
        requestGpsCenter(respectPan = false)
    }

    private fun finishOpeningPlacement() {
        if (openingPlaced || maplibreMap == null) return
        openingPlaced = true
        val announce = ProtomapsDownloads.state.value is ProtomapsDownloadState.Idle
        if (!gpsProviderOn()) {
            centerCamera(archiveLat, archiveLon, archiveZoom)
            if (announce) showDetails(getString(R.string.map_start_middle))
            return
        }
        if (!hasLocationPermission()) {
            centerOnNextFix = true
            locationPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            return
        }
        requestGpsCenter(respectPan = true, announce = announce)
    }

    private fun centerOnMiddle(message: String) {
        centerCamera(archiveLat, archiveLon, archiveZoom)
        showDetails(message)
    }

    private fun gpsProviderOn(): Boolean {
        val manager = getSystemService(LocationManager::class.java) ?: return false
        return runCatching { manager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(defaultValue = false)
    }

    private fun requestGpsCenter(respectPan: Boolean, announce: Boolean = true) {
        val manager = getSystemService(LocationManager::class.java)
        if (manager == null || !gpsProviderOn() || !hasLocationPermission()) {
            centerCamera(archiveLat, archiveLon, archiveZoom)
            if (announce) showDetails(getString(R.string.map_start_middle))
            return
        }
        val last = lastKnownFix(manager, LocationManager.GPS_PROVIDER)
        if (last != null && !(respectPan && userMovedMap)) {
            noteHeadingFix(last.latitude, last.longitude)
            centerCamera(last.latitude, last.longitude, 13.0)
            if (announce) showDetails(getString(R.string.map_start_gps))
            return
        }
        if (announce) showDetails(getString(R.string.map_gps_waiting))
        listenForGps(GpsWait.CENTER, respectPan, announce)
    }

    private fun captureGpsPin() {
        if (!hasLocationPermission()) {
            showDetails(getString(R.string.map_gps_permission))
            return
        }
        val manager = getSystemService(LocationManager::class.java) ?: run {
            showDetails(getString(R.string.map_gps_unavailable))
            return
        }
        val provider = when {
            manager.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> null
        }
        if (provider == null) {
            showDetails(getString(R.string.map_gps_unavailable))
            return
        }
        val last = lastKnownFix(manager, provider)
        if (last != null) {
            noteHeadingFix(last.latitude, last.longitude)
            offerGpsPin(last)
            return
        }
        showDetails(getString(R.string.map_gps_waiting))
        if (provider == LocationManager.GPS_PROVIDER) {
            listenForGps(GpsWait.PIN, respectPan = false, announce = true)
            return
        }
        listenForProvider(provider, GpsWait.PIN)
    }

    private fun listenForGps(wait: GpsWait, respectPan: Boolean, announce: Boolean) {
        if (gpsWait != GpsWait.NONE) {
            if (wait == GpsWait.PIN) gpsWait = GpsWait.PIN
            gpsRespectPan = respectPan
            gpsAnnounce = announce
            return
        }
        listenForProvider(LocationManager.GPS_PROVIDER, wait, respectPan, announce)
    }

    @SuppressLint("MissingPermission")
    private fun listenForProvider(
        provider: String,
        wait: GpsWait,
        respectPan: Boolean = false,
        announce: Boolean = true,
    ) {
        val manager = getSystemService(LocationManager::class.java) ?: return
        gpsWait = wait
        gpsRespectPan = respectPan
        gpsAnnounce = announce
        val use = gpsUse
        val listener = LocationListener { location ->
            if (use != gpsUse) return@LocationListener
            noteHeadingFix(location.latitude, location.longitude)
            val mode = gpsWait
            val pan = gpsRespectPan
            val say = gpsAnnounce
            stopGpsUpdates()
            if (mode == GpsWait.PIN) {
                offerGpsPin(location)
                return@LocationListener
            }
            if (pan && userMovedMap) return@LocationListener
            centerCamera(location.latitude, location.longitude, 13.0)
            if (say) showDetails(getString(R.string.map_start_gps))
        }
        gpsListener = listener
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= 31 && provider == LocationManager.GPS_PROVIDER) {
                val request = LocationRequest.Builder(1_000L)
                    .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY)
                    .setMinUpdateIntervalMillis(1_000L)
                    .setMaxUpdates(1)
                    .build()
                manager.requestLocationUpdates(provider, request, mainExecutor, listener)
            } else {
                @Suppress("DEPRECATION")
                manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
            }
        }.isSuccess
        if (!started) {
            gpsListener = null
            gpsWait = GpsWait.NONE
            if (announce) showDetails(getString(R.string.map_gps_unavailable))
        }
    }

    private fun offerGpsPin(location: Location) {
        showPinEditor(
            existing = null,
            latitude = location.latitude,
            longitude = location.longitude,
            source = MapMemoryPin.SOURCE_GPS,
            accuracy = if (location.hasAccuracy()) location.accuracy else null,
        )
    }

    private fun stopGpsUpdates() {
        gpsUse += 1
        gpsWait = GpsWait.NONE
        val listener = gpsListener ?: return
        gpsListener = null
        if (!hasLocationPermission()) return
        getSystemService(LocationManager::class.java)?.removeUpdates(listener)
    }

    private enum class GpsWait { NONE, CENTER, PIN }

    @SuppressLint("MissingPermission")
    private fun lastKnownFix(manager: LocationManager, provider: String): Location? {
        return runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
        return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
    }


    private fun showRegionList(
        titleRes: Int,
        onPick: (MapRegion) -> Unit,
    ) {
        ensureRegions { loaded ->
            val view = layoutInflater.inflate(R.layout.dialog_map_list, null)
            val search = view.findViewById<EditText>(R.id.edit_map_search)
            val list = view.findViewById<ListView>(R.id.list_map_rows)
            val empty = view.findViewById<TextView>(R.id.tv_map_list_empty)
            var shown = loaded
            fun render(query: String) {
                val trimmed = query.trim()
                shown = loaded.filter { region ->
                    region.kind != "multi" &&
                        (trimmed.isEmpty() ||
                            region.name.contains(trimmed, ignoreCase = true) ||
                            region.id.contains(trimmed, ignoreCase = true))
                }.sortedWith(regionOrder)
                list.adapter = ArrayAdapter(
                    this,
                    R.layout.item_map_line,
                    android.R.id.text1,
                    shown.map { region -> downloadLine(region) },
                )
                val nothing = shown.isEmpty()
                empty.visibility = if (nothing) View.VISIBLE else View.GONE
                empty.text = getString(R.string.map_memory_empty)
                list.visibility = if (nothing) View.GONE else View.VISIBLE
            }
            search.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    render(s?.toString().orEmpty())
                }
            })
            render("")
            val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
                .setTitle(titleRes)
                .setView(view)
                .setNegativeButton(android.R.string.cancel, null)
                .create()
            list.setOnItemClickListener { _, _, position, _ ->
                val region = shown.getOrNull(position) ?: return@setOnItemClickListener
                dialog.dismiss()
                onPick(region)
            }
            dialog.setOnShowListener { styleDialog(dialog) }
            dialog.show()
        }
    }

    private fun ensureRegions(onReady: (List<MapRegion>) -> Unit) {
        if (regions.isNotEmpty()) {
            onReady(regions)
            return
        }
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching { MapRegionCatalog.load(this@MapViewerActivity) }.getOrDefault(emptyList())
            }
            regions = loaded
            if (loaded.isEmpty()) showDetails(getString(R.string.map_regions_missing))
            else onReady(loaded)
        }
    }

    private fun regionIdFor(latitude: Double, longitude: Double): String? {
        return MapRegionCatalog.containingState(regions, latitude, longitude)?.id
    }

    private fun downloadLine(region: MapRegion): String {
        val saved = runCatching { ProtomapsFiles.destination(this, region.id) }.getOrNull()
        val mark = if (saved != null && saved.isFile && saved.length() > PmTiles.HEADER_BYTES) " · saved" else ""
        return "${region.name}\n${region.id}$mark"
    }

    private fun pinLine(pin: MapMemoryPin): String {
        return "${pin.title}\n${formatPinCoords(pin.latitude, pin.longitude, pin.accuracyMeters)} · ${sourceLabel(pin.source)}"
    }

    private fun pinMessage(pin: MapMemoryPin): String {
        val notes = pin.notes.ifBlank { "" }
        val head = formatPinCoords(pin.latitude, pin.longitude, pin.accuracyMeters) +
            "\n" + sourceLabel(pin.source)
        return if (notes.isBlank()) head else head + "\n" + notes
    }

    private fun formatPinCoords(latitude: Double, longitude: Double, accuracy: Float?): String {
        val base = getString(R.string.map_pin_coords, latitude, longitude)
        return if (accuracy == null) base else base + "\n" + getString(R.string.map_pin_accuracy, accuracy)
    }

    private fun sourceLabel(source: String): String {
        return if (source == MapMemoryPin.SOURCE_GPS) {
            getString(R.string.map_source_gps)
        } else {
            getString(R.string.map_source_tap)
        }
    }

    private fun styleDialog(dialog: AlertDialog) {
        val bg = ContextCompat.getColor(this, R.color.bg_dark)
        val ink = ContextCompat.getColor(this, R.color.text_primary)
        dialog.window?.setBackgroundDrawable(bg.toDrawable())
        dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.setTextColor(ink)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(ink)
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(ink)
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(ink)
    }


    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"
        private const val EXTRA_MAP_PATH = "extra_map_path"
        const val EXTRA_RETURN_MEASURE = "extra_return_measure"
        const val EXTRA_MEASURE_METRES = "extra_measure_metres"
        private const val PIN_IMAGE = "ark-pin"

        fun createIntent(context: Context, isRedFilterActive: Boolean, mapPath: String? = null): Intent {
            return Intent(context, MapViewerActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
                mapPath?.let { putExtra(EXTRA_MAP_PATH, it) }
            }
        }

    }
}
