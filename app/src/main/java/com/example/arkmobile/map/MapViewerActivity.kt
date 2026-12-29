package com.example.arkmobile.map

import com.example.arkmobile.ArkActivity


import com.example.arkmobile.TopToast
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.widget.Toast
import com.example.arkmobile.AiChatActivity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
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
import android.view.Surface
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ListView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.toColorInt
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.SettingsManager
import com.example.arkmobile.library.LibraryDownloadService
import com.example.arkmobile.storage.StorageCapacity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MapViewerActivity : ArkActivity() {

    private lateinit var mapManager: OfflineMapManager
    private lateinit var memoryRepository: MapMemoryRepository
    private var isRedFilterActive = false
    private var openMapFile: File? = null
    private var regions: List<MapRegion> = emptyList()
    private var survivalJob: Job? = null
    private val styleLayers = listOf(
        MapLayer.STREETS to ProtomapsStyle.STREETS,
        MapLayer.TRAILS to ProtomapsStyle.TRAILS,
        MapLayer.RAILROAD to ProtomapsStyle.RAIL,
        MapLayer.WATERWAYS to ProtomapsStyle.WATER,
        MapLayer.BUILDINGS to ProtomapsStyle.BUILDINGS,
        MapLayer.NAMES to ProtomapsStyle.NAMES,
    )
    private val visibleLayers = styleLayers.asSequence().map { (layer, _) -> layer }.toMutableSet()
    private var continuousLocationListener: LocationListener? = null
    private var fallbackNetworkListener: LocationListener? = null
    private var lastLocation: Location? = null
    private var pendingGpsPinOffer = false
    private var pendingGpsPinRequest = false
    private var centerOnNextFix = false
    private var openingPlaced = false
    private var userMovedMap = false
    private var pendingCenter: PendingCenter? = null

    private data class PendingCenter(val latitude: Double, val longitude: Double, val zoom: Double)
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
            updateUserLocationMarker()
        }
    }
    private var mapView: MapView? = null
    private var maplibreMap: MapLibreMap? = null
    private var pendingArchive: File? = null
    private var downloadSeen = 0L
    private val optionalOn = HashSet<String>()
    private var pickingRoute: TravelMode? = null
    private var terrainTicket = 0
    private val routeListener: (RouteProgress?) -> Unit = { progress ->
        refreshRouteUi()
        followRoute(progress)
    }
    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        if (RouteSession.active) NavigationGuidanceService.start(this)
    }
    private var archiveLat = 39.8
    private var archiveLon = -98.6
    private var archiveZoom = 3.5

    private val locationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val centering = centerOnNextFix
        centerOnNextFix = false
        if (!granted) {
            if (centering) centerOnSavedOrMiddle(getString(R.string.map_start_middle))
            else showDetails(getString(R.string.map_gps_permission))
            return@registerForActivityResult
        }
        startContinuousLocationUpdates()
        if (centering) {
            userMovedMap = false
            onLocate()
        } else if (pendingGpsPinRequest) {
            pendingGpsPinRequest = false
            captureGpsPin()
        }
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
        loadOptionalPrefs()
        lifecycleScope.launch {
            ElevationDownloads.state.collect { state ->
                when (state) {
                    ElevationDownloadState.Idle -> Unit
                    is ElevationDownloadState.Running -> showDetails(
                        "${state.name} · ${state.written} / ${state.total}",
                    )
                    is ElevationDownloadState.Ready -> {
                        showDetails(getString(R.string.map_elevation_ready))
                        refreshTerrain()
                    }
                    is ElevationDownloadState.Failed -> showDetails(state.message)
                }
            }
        }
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
        RouteSession.listen(routeListener)
        refreshRouteUi()
    }

    override fun onResume() {
        super.onResume()
        mapView?.onResume()
        if (hasLocationPermission()) {
            startContinuousLocationUpdates()
        }
        if (headingWanted) syncHeadingListener()
    }

    override fun onPause() {
        saveLastCameraPosition()
        stopContinuousLocationUpdates()
        if (headingListening) {
            mapHeading.stop()
            headingListening = false
        }
        mapView?.onPause()
        super.onPause()
    }

    override fun onStop() {
        RouteSession.unlisten(routeListener)
        saveLastCameraPosition()
        stopContinuousLocationUpdates()
        mapView?.onStop()
        super.onStop()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapView?.onLowMemory()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        saveLastCameraPosition()
        super.onSaveInstanceState(outState)
        mapView?.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        stopContinuousLocationUpdates()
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
        findViewById<MaterialButton>(R.id.btn_route_cancel).setOnClickListener { stopNavigation() }
        findViewById<MaterialButton>(R.id.btn_route_steps).setOnClickListener { showRouteSteps() }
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
                    val body = runCatching { mapManager.describeMapFile(file) }.getOrDefault("")
                    (header + body).take(4000).takeIf { it.isNotBlank() }
                }.getOrNull()
            }
            if (isDestroyed) return@launch
            if (excerpt.isNullOrBlank()) {
                TopToast.makeText(this@MapViewerActivity, getString(R.string.library_zim_empty_article), Toast.LENGTH_LONG).show()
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
        ready.addOnCameraIdleListener {
            pendingCenter = null
            saveLastCameraPosition()
        }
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
            val picking = pickingRoute
            if (picking != null) {
                pickingRoute = null
                hidePinPopup()
                MapRouteUi.routeTo(
                    activity = this,
                    archives = installedBasemaps(),
                    origin = currentOrigin(),
                    destination = LonLat(latLng.longitude, latLng.latitude),
                    name = getString(R.string.map_route_destination),
                    mode = picking,
                    style = { styleDialog(it) },
                    onRoute = ::beginRoute,
                )
                return@addOnMapClickListener true
            }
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
        ready.style?.let { setupUserLocationLayers(it) }
        updateUserLocationMarker()
    }

    private fun zoom(direction: Int) {
        val map = maplibreMap ?: return
        val update = if (direction > 0) CameraUpdateFactory.zoomIn() else CameraUpdateFactory.zoomOut()
        map.animateCamera(update)
    }

    private fun centerCamera(latitude: Double, longitude: Double, zoom: Double?, animate: Boolean = true) {
        val map = maplibreMap ?: return
        val current = map.cameraPosition
        val targetZoom = zoom ?: current.zoom
        val pending = pendingCenter
        if (pending != null &&
            kotlin.math.abs(pending.latitude - latitude) < 1e-6 &&
            kotlin.math.abs(pending.longitude - longitude) < 1e-6 &&
            kotlin.math.abs(pending.zoom - targetZoom) < 1e-3
        ) return
        val currentTarget = current.target
        if (currentTarget != null &&
            kotlin.math.abs(currentTarget.latitude - latitude) < 1e-6 &&
            kotlin.math.abs(currentTarget.longitude - longitude) < 1e-6 &&
            kotlin.math.abs(current.zoom - targetZoom) < 1e-3
        ) return
        val target = CameraPosition.Builder(current)
            .target(LatLng(latitude, longitude))
            .zoom(targetZoom)
            .build()
        val update = CameraUpdateFactory.newCameraPosition(target)
        if (animate && pending == null) {
            // MapLibre 13.8 corrupts the camera when a fly-to starts while another is running.
            map.animateCamera(update, 500)
            pendingCenter = PendingCenter(latitude, longitude, targetZoom)
        } else {
            pendingCenter = null
            map.moveCamera(update)
        }
    }

    private fun applyEmpty(map: MapLibreMap) {
        map.setStyle(Style.Builder().fromJson(ProtomapsStyle.empty())) {
            reloadPins()
            reloadMeasure()
            reloadRouteLine()
            refreshTerrain()
            setupUserLocationLayers(it)
            updateUserLocationMarker()
            finishOpeningPlacement()
        }
    }

    private fun applyArchive(map: MapLibreMap, file: File) {
        val files = installedBasemaps().toMutableList()
        if (files.none { it.absolutePath == file.absolutePath }) files += file
        showBasemaps(map, files, file, placeOpening = !openingPlaced)
    }

    private fun showBasemaps(
        map: MapLibreMap,
        files: List<File>,
        focus: File,
        placeOpening: Boolean,
        keepCamera: Boolean = false,
    ) {
        if (files.isEmpty()) {
            openMapFile = null
            applyEmpty(map)
            return
        }
        val focusFile = files.firstOrNull { it.absolutePath == focus.absolutePath } ?: files.last()
        rememberCenter(focusFile)
        openMapFile = focusFile
        findViewById<TextView>(R.id.tv_map_title).text = if (files.size == 1) {
            focusFile.nameWithoutExtension
        } else {
            getString(R.string.map_regions_open, files.size)
        }
        findViewById<TextView>(R.id.tv_map_subtitle).text = getString(R.string.map_credit)
        val camera = map.cameraPosition
        map.setStyle(Style.Builder().fromJson(ProtomapsStyle.forFiles(files))) {
            setupEmergencyMarkerImages(it)
            reloadPins()
            reloadMeasure()
            reloadRouteLine()
            applyLayerVisibility()
            applyOptionalVisibility()
            refreshTerrain()
            setupUserLocationLayers(it)
            updateUserLocationMarker()
            when {
                keepCamera -> map.cameraPosition = camera
                placeOpening -> finishOpeningPlacement()
                else -> centerCamera(archiveLat, archiveLon, archiveZoom)
            }
        }
        ensureSurvivalFiles()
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
            val shown = layer in visibleLayers
            for (id in ids) setStyleVisible(style, id, shown)
        }
    }

    private fun setStyleVisible(style: Style, id: String, shown: Boolean) {
        val value = if (shown) Property.VISIBLE else Property.NONE
        fun apply(layerId: String) {
            style.getLayer(layerId)?.setProperties(PropertyFactory.visibility(value))
        }
        apply(id)
        apply("$id-icon")
        apply("$id-label")
        apply("$id-count")
        for (index in 0 until 32) {
            apply("$id@$index")
            apply("$id-icon@$index")
            apply("$id-label@$index")
            apply("$id-count@$index")
        }
    }

    private fun setupEmergencyMarkerImages(style: Style) {
        val density = resources.displayMetrics.density
        for (marker in MapEmergencyMarkers.ALL) {
            if (style.getImage(marker.imageId) == null) {
                style.addImage(marker.imageId, MapEmergencyMarkers.glyphBitmap(marker.glyph, density))
            }
        }
    }

    /** Builds a missing survival file for each open state, then reloads the style once. */
    private fun ensureSurvivalFiles() {
        if (survivalJob?.isActive == true) return
        survivalJob = lifecycleScope.launch(Dispatchers.IO) {
            val loaded = runCatching { MapRegionCatalog.load(this@MapViewerActivity) }.getOrDefault(emptyList())
            if (loaded.isNotEmpty()) {
                withContext(Dispatchers.Main) { regions = loaded }
            }
            val failed = HashSet<String>()
            var built = false
            while (isActive) {
                val stale = installedBasemaps().filter {
                    it.absolutePath !in failed && !SurvivalPois.isFresh(it)
                }
                if (stale.isEmpty()) break
                withContext(Dispatchers.Main) {
                    showDetails(getString(R.string.map_survival_preparing))
                }
                for (file in stale) {
                    if (!isActive) return@launch
                    val result = runCatching {
                        SurvivalPois.build(file, loaded, cancelled = { !isActive })
                    }
                    if (!isActive) return@launch
                    if (result.isFailure || !SurvivalPois.isFresh(file)) {
                        failed += file.absolutePath
                        withContext(Dispatchers.Main) {
                            showDetails(getString(R.string.map_survival_failed))
                        }
                    } else {
                        built = true
                    }
                }
            }
            if (!built || !isActive) return@launch
            withContext(Dispatchers.Main) {
                val map = maplibreMap ?: return@withContext
                val files = installedBasemaps()
                val focus = openMapFile?.let { open ->
                    files.firstOrNull { it.absolutePath == open.absolutePath }
                } ?: files.maxByOrNull { it.lastModified() } ?: return@withContext
                showDetails(getString(R.string.map_survival_ready))
                showBasemaps(map, files, focus, placeOpening = false, keepCamera = true)
            }
        }
    }

    private fun applyOptionalVisibility() {
        val style = maplibreMap?.style ?: return
        val shown = HashSet<String>()
        for (layer in MapDataCatalog.layers) {
            if (layer.id in optionalOn) shown += layer.styleIds
        }
        val ids = MapDataCatalog.layers.flatMap { it.styleIds }.toSet()
        for (id in ids) setStyleVisible(style, id, id in shown)
    }

    private fun loadOptionalPrefs() {
        val prefs = getSharedPreferences(PREF_MAP_STATE, Context.MODE_PRIVATE)
        optionalOn.clear()
        // Elevation files downloaded by older builds were never switched on.
        // When the tiles exist and no explicit preference was saved, show
        // elevation by default so those downloads appear on the map.
        val hasElevation = runCatching {
            ElevationFiles.hasAny(ElevationFiles.directory(this))
        }.getOrDefault(false)
        val defaults = MapDataCatalog.defaultOptionalIds(hasElevation)
        for (layer in MapDataCatalog.layers) {
            if (layer.styleIds.isEmpty() && layer.id !in MapDataCatalog.DEM_IDS) continue
            if (prefs.getBoolean(optionalKey(layer.id), layer.id in defaults)) optionalOn += layer.id
        }
    }

    private fun setOptional(layer: CatalogLayer, on: Boolean) {
        if (on) optionalOn += layer.id else optionalOn -= layer.id
        getSharedPreferences(PREF_MAP_STATE, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(optionalKey(layer.id), on)
            .apply()
        applyOptionalVisibility()
        if (layer.id in MapDataCatalog.DEM_IDS) refreshTerrain()
    }

    private fun optionalKey(id: String): String = "map_opt_$id"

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
        ensureRegions { loaded ->
            val usable = StorageCapacity.forDirectory(LibraryStorageManager(this).mapsDir)?.usableBytes
            MapCatalogDialogs.showRegions(
                activity = this,
                regions = loaded,
                installedBytes = { region ->
                    val file = runCatching { ProtomapsFiles.destination(this, region.id) }.getOrNull()
                    if (file != null && ProtomapsFiles.isInstalled(file)) file.length() else 0L
                },
                resumableBytes = { region ->
                    val file = runCatching { ProtomapsFiles.destination(this, region.id) }.getOrNull()
                    if (file == null) 0L else ProtomapsTransfer.resumableWritten(file)
                },
                usableBytes = usable,
                onDownload = { chosen -> enqueueRegions(chosen, update = false) },
                onUpdate = { chosen -> enqueueRegions(chosen, update = true) },
                onRemove = { chosen -> removeRegions(chosen) },
                style = { styleDialog(it) },
            )
        }
    }

    private fun enqueueRegions(chosen: List<MapRegion>, update: Boolean) {
        if (chosen.isEmpty()) {
            showDetails(getString(if (update) R.string.map_update_none else R.string.map_download_none))
            return
        }
        for (region in chosen) ProtomapsDownloadService.start(this, region, update)
        showDetails(getString(if (update) R.string.map_update_started else R.string.map_download_batch, chosen.size))
    }

    private fun removeRegions(chosen: List<MapRegion>) {
        if (chosen.isEmpty()) {
            showDetails(getString(R.string.map_remove_none))
            return
        }
        var removed = 0
        for (region in chosen) {
            val file = runCatching { ProtomapsFiles.destination(this, region.id) }.getOrNull() ?: continue
            if (mapManager.deleteImportedMap(file)) {
                ProtomapsFiles.deleteSidecars(file)
                removed += 1
            }
        }
        if (removed == 0) {
            showDetails(getString(R.string.map_remove_failed))
            return
        }
        reloadInstalled(placeOpening = false)
        showDetails(getString(R.string.map_remove_kept_pins))
    }

    private fun installedBasemaps(): List<File> {
        val dir = LibraryStorageManager(this).mapsDir
        return dir.listFiles().orEmpty()
            .filter { ProtomapsFiles.isBasemap(it) }
            .sortedBy { it.name }
    }

    private fun reloadInstalled(placeOpening: Boolean) {
        val files = installedBasemaps()
        val map = maplibreMap
        if (map == null) {
            pendingArchive = files.maxByOrNull { it.lastModified() }
            return
        }
        if (files.isEmpty()) {
            openMapFile = null
            pendingArchive = null
            applyEmpty(map)
            updateRemoveButton()
            return
        }
        val focus = files.maxBy { it.lastModified() }
        showBasemaps(map, files, focus, placeOpening)
        updateRemoveButton()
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
                    .filter { ProtomapsFiles.isBasemap(it) }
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
            R.id.btn_route_steps,
            R.id.btn_route_cancel,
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
        val cx = width / 2f
        val headY = 10f * density
        val headRadius = 8f * density
        val tipY = height - density
        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x38000000
            style = Paint.Style.FILL
        }
        canvas.drawOval(
            cx - 1.2f * density,
            tipY - 3.4f * density,
            cx + 5.2f * density,
            tipY - 1.1f * density,
            shadow,
        )
        val stemShade = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#7F1212".toColorInt()
            strokeWidth = 3.1f * density
            strokeCap = Paint.Cap.ROUND
        }
        val stem = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#B71C1C".toColorInt()
            strokeWidth = 2.3f * density
            strokeCap = Paint.Cap.ROUND
        }
        val stemTop = headY + headRadius * 0.35f
        canvas.drawLine(cx + 0.55f * density, stemTop, cx + 0.55f * density, tipY, stemShade)
        canvas.drawLine(cx - 0.25f * density, stemTop, cx - 0.15f * density, tipY, stem)
        val head = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx - headRadius * 0.38f,
                headY - headRadius * 0.42f,
                headRadius * 1.65f,
                intArrayOf("#FF8A80".toColorInt(), "#E53935".toColorInt(), "#B71C1C".toColorInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(cx, headY, headRadius, head)
        val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#8E1515".toColorInt()
            style = Paint.Style.STROKE
            strokeWidth = 0.7f * density
        }
        canvas.drawCircle(cx, headY, headRadius - 0.35f * density, rim)
        val highlight = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x38FFFFFF }
        canvas.drawCircle(cx - headRadius * 0.32f, headY - headRadius * 0.36f, headRadius * 0.22f, highlight)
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

    private fun noteHeadingFix(location: Location) {
        headingLat = location.latitude
        headingLon = location.longitude
        if (location.hasBearing() && (!location.hasSpeed() || location.speed > 0.5f)) {
            lastAzimuth = location.bearing
            if (headingWanted) positionHeadingArrow()
        }
        if (headingListening) mapHeading.setLocationFix(location)
        updateUserLocationMarker()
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
        val base = styleLayers.map { (layer, _) ->
            MapCatalogDialogs.BaseLayerOption(
                id = layer.storageKey,
                label = getString(layer.labelRes),
                checked = layer in visibleLayers,
            )
        }
        MapCatalogDialogs.showLayers(
            activity = this,
            baseLayers = base,
            onBaseToggle = { index, checked ->
                val layer = styleLayers.getOrNull(index)?.first
                if (layer != null) {
                    if (checked) visibleLayers += layer else visibleLayers -= layer
                    applyLayerVisibility()
                }
            },
            installedRegionNames = installedRegionNames(),
            enabled = optionalOn,
            onToggle = { layer, on -> setOptional(layer, on) },
            onNeedBasicMap = { _ -> showDownloadDialog() },
            hasElevation = ElevationFiles.hasAny(ElevationFiles.directory(this)),
            onNeedElevation = { layer ->
                MapElevationUi.offer(this, installedBasemaps(), { styleDialog(it) }) {
                    // Remember the layer the user asked for. Starting the
                    // download calls this immediately, so Ready can draw the
                    // overlay as soon as the tiles land.
                    setOptional(layer, true)
                }
            },
            onDeleteElevation = {
                MapElevationUi.confirmDelete(this, { styleDialog(it) }) { deleteElevation() }
            },
            style = { styleDialog(it) },
        )
    }

    private fun installedRegionNames(): List<String> {
        val saved = installedBasemaps().map { it.nameWithoutExtension.removePrefix("protomaps-") }.toSet()
        val named = regions.filter { it.id.lowercase() in saved }.map { it.name }
        return named.ifEmpty { saved.toList() }
    }

    private fun currentOrigin(): LonLat? {
        if (!headingLat.isNaN() && !headingLon.isNaN()) return LonLat(headingLon, headingLat)
        val target = maplibreMap?.cameraPosition?.target ?: return null
        return LonLat(target.longitude, target.latitude)
    }

    private fun beginRoute(route: RouteResult, mode: TravelMode, name: String, destination: LonLat) {
        userMovedMap = false
        pickingRoute = null
        RouteSession.start(
            route = route,
            mode = mode,
            destination = destination,
            destinationName = name,
            mapPaths = installedBasemaps().map { it.absolutePath },
        )
        if (!headingLat.isNaN() && !headingLon.isNaN()) {
            val at = LonLat(headingLon, headingLat)
            RouteSession.lastFix = at
            RouteSession.update(RoadRouter.progress(route, at))
        }
        reloadRouteLine()
        refreshRouteUi()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (RouteSession.active) {
            NavigationGuidanceService.start(this)
        }
    }

    private fun stopNavigation() {
        pickingRoute = null
        NavigationGuidanceService.stop(this)
        RouteSession.clear()
        refreshRouteUi()
        reloadRouteLine()
    }

    private fun showRouteSteps() {
        val route = RouteSession.route ?: return
        val lines = route.maneuvers.map { maneuver ->
            val distance = formatDistance(maneuver.distanceMeters)
            "$distance · ${maneuver.instruction}"
        }.toTypedArray()
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.map_route_steps)
            .setItems(lines, null)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        dialog.setOnShowListener { styleDialog(dialog) }
        dialog.show()
    }

    private fun refreshRouteUi() {
        val banner = findViewById<View>(R.id.route_banner) ?: return
        val label = findViewById<TextView>(R.id.tv_route_banner) ?: return
        val route = RouteSession.route
        if (route == null) {
            banner.visibility = View.GONE
            return
        }
        banner.visibility = View.VISIBLE
        val progress = RouteSession.progress
        val mode = when (RouteSession.mode) {
            TravelMode.WALK -> getString(R.string.map_route_mode_walk)
            TravelMode.BICYCLE -> getString(R.string.map_route_mode_bike)
            TravelMode.DRIVE -> getString(R.string.map_route_mode_drive)
        }
        if (progress == null) {
            label.text = getString(R.string.map_route_notification_to, RouteSession.destinationName) + "\n" + mode
            return
        }
        val etaMillis = System.currentTimeMillis() + (progress.remainingSeconds * 1000.0).toLong()
        val eta = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(java.util.Date(etaMillis))
        val off = if (progress.offRoute) "\n" + getString(R.string.map_route_off) else ""
        label.text = progress.nextInstruction + "\n" +
            formatDistance(progress.distanceToNextMeters) + " · " +
            formatDistance(progress.remainingMeters) + " · " + eta + " · " + mode + off
        reloadRouteLine()
    }

    private fun followRoute(progress: RouteProgress?) {
        if (progress == null || !RouteSession.following || userMovedMap) return
        val fix = RouteSession.lastFix ?: return
        val map = maplibreMap ?: return
        map.animateCamera(
            CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder()
                    .target(LatLng(fix.lat, fix.lon))
                    .zoom(16.0)
                    .bearing(progress.upcomingBearing)
                    .build(),
            ),
        )
    }

    private fun reloadRouteLine() {
        val style = maplibreMap?.style ?: return
        val route = RouteSession.route
        val line = if (route != null && route.points.size >= 2) {
            Feature.fromGeometry(
                LineString.fromLngLats(route.points.map { point -> Point.fromLngLat(point.lon, point.lat) }),
            )
        } else {
            null
        }
        val collection = FeatureCollection.fromFeatures(listOfNotNull(line))
        val existing = style.getSource("road-route") as? GeoJsonSource
        if (existing == null) {
            style.addSource(GeoJsonSource("road-route", collection))
            style.addLayer(
                LineLayer("road-route-layer", "road-route").withProperties(
                    PropertyFactory.lineColor("#E6A15C"),
                    PropertyFactory.lineWidth(5f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                ),
            )
        } else {
            existing.setGeoJson(collection)
        }
    }

    private fun refreshTerrain() {
        val ticket = ++terrainTicket
        val modes = optionalOn.intersect(MapDataCatalog.DEM_IDS)
        val directory = ElevationFiles.directory(this)
        if (modes.isEmpty() || !ElevationFiles.hasAny(directory)) {
            maplibreMap?.style?.let { TerrainOverlay.clear(it) }
            return
        }
        lifecycleScope.launch {
            val prepared = withContext(Dispatchers.IO) {
                runCatching { TerrainOverlay.prepare(directory, modes) }.getOrNull()
            } ?: return@launch
            if (ticket != terrainTicket) return@launch
            val style = maplibreMap?.style ?: return@launch
            runCatching { TerrainOverlay.attach(style, prepared) }
        }
    }

    private fun deleteElevation() {
        ElevationFiles.deleteAll(ElevationFiles.directory(this))
        for (id in MapDataCatalog.DEM_IDS) setOptional(MapDataCatalog.byId(id) ?: continue, false)
        refreshTerrain()
        showDetails(getString(R.string.map_elevation_delete))
    }

    private fun showBearing(pin: MapMemoryPin) {
        val gps = !headingLat.isNaN() && !headingLon.isNaN()
        val target = maplibreMap?.cameraPosition?.target
        val fromLat = if (gps) headingLat else target?.latitude
        val fromLon = if (gps) headingLon else target?.longitude
        if (fromLat == null || fromLon == null) {
            showDetails(getString(R.string.map_gps_unavailable))
            return
        }
        val line = MapNavigation.straightLine(fromLat, fromLon, pin.latitude, pin.longitude)
        val bearing = "%03.0f°".format(java.util.Locale.US, line.bearingDegrees)
        val message = getString(R.string.map_navigate_intro) + "\n\n" + getString(
            R.string.map_navigate_result,
            if (gps) getString(R.string.map_navigate_from_gps) else getString(R.string.map_navigate_from_center),
            pin.title,
            formatDistance(line.meters),
            bearing,
            MapNavigation.compassPoint(line.bearingDegrees),
        )
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.map_bearing_title)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton(R.string.map_navigate_heading) { _, _ -> setHeadingWanted(true) }
            .create()
        dialog.setOnShowListener { styleDialog(dialog) }
        dialog.show()
        showDetails(message)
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
        val builder = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(if (existing == null) R.string.map_pin_new else R.string.map_pin_edit)
            .setView(view)
            .setPositiveButton(R.string.map_pin_save, null)
            .setNegativeButton(android.R.string.cancel, null)
        if (existing != null) builder.setNeutralButton(R.string.map_pin_delete, null)
        val dialog = builder.create()
        dialog.setOnShowListener {
            styleDialog(dialog)
            if (existing != null) {
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor("#B71C1C".toColorInt())
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                    confirmDeletePin(existing, dialog)
                }
            }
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

    /** Confirms before removing a saved pin. Cancel leaves the editor and the pin in place. */
    private fun confirmDeletePin(pin: MapMemoryPin, editor: AlertDialog) {
        val confirm = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.map_delete_pin_title)
            .setMessage(getString(R.string.map_delete_pin_message, pin.title))
            .setPositiveButton(R.string.map_pin_delete) { _, _ ->
                memoryRepository.deletePin(pin.id)
                if (popupPin?.id == pin.id) hidePinPopup()
                reloadPins()
                showDetails(getString(R.string.map_pin_deleted, pin.title))
                editor.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        confirm.setOnShowListener { styleDialog(confirm) }
        confirm.show()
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
                ProtomapsFiles.deleteSidecars(file)
                reloadInstalled(placeOpening = false)
                showDetails(getString(R.string.map_remove_kept_pins))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { styleDialog(dialog) }
        dialog.show()
    }

    @SuppressLint("MissingPermission")
    private fun startContinuousLocationUpdates() {
        if (!hasLocationPermission()) return
        val manager = getSystemService(LocationManager::class.java) ?: return
        if (continuousLocationListener != null) return

        val listener = LocationListener { location ->
            onLocationFix(location)
        }
        continuousLocationListener = listener

        val provider = when {
            manager.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> null
        }

        if (provider != null) {
            runCatching {
                if (Build.VERSION.SDK_INT >= 31 && provider == LocationManager.GPS_PROVIDER) {
                    val request = LocationRequest.Builder(1_000L)
                        .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY)
                        .setMinUpdateIntervalMillis(500L)
                        .build()
                    manager.requestLocationUpdates(provider, request, mainExecutor, listener)
                } else {
                    @Suppress("DEPRECATION")
                    manager.requestLocationUpdates(provider, 1_000L, 0f, listener, Looper.getMainLooper())
                }
            }

            if (provider == LocationManager.GPS_PROVIDER && manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                val netListener = LocationListener { location ->
                    val now = System.currentTimeMillis()
                    val lastTime = lastLocation?.time ?: 0L
                    if (now - lastTime > 5_000L) {
                        onLocationFix(location)
                    }
                }
                fallbackNetworkListener = netListener
                runCatching {
                    @Suppress("DEPRECATION")
                    manager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2_000L, 0f, netListener, Looper.getMainLooper())
                }
            }

            val last = lastKnownFix(manager, provider)
            if (last != null && lastLocation == null) {
                onLocationFix(last)
            }
        }
    }

    private fun stopContinuousLocationUpdates() {
        val manager = getSystemService(LocationManager::class.java) ?: return
        val listener = continuousLocationListener
        if (listener != null) {
            runCatching { manager.removeUpdates(listener) }
            continuousLocationListener = null
        }
        val netListener = fallbackNetworkListener
        if (netListener != null) {
            runCatching { manager.removeUpdates(netListener) }
            fallbackNetworkListener = null
        }
    }

    private fun onLocationFix(location: Location) {
        val currentLast = lastLocation
        if (currentLast != null && location.time < currentLast.time) return

        if (location.hasAccuracy() && location.accuracy > 200f) {
            val now = System.currentTimeMillis()
            val lastTime = currentLast?.time ?: 0L
            if (now - lastTime < 15_000L) return
        }

        lastLocation = location
        noteHeadingFix(location)

        if (pendingGpsPinOffer) {
            pendingGpsPinOffer = false
            offerGpsPin(location)
        }

        if (!userMovedMap) {
            if (RouteSession.active) {
                val at = LonLat(location.longitude, location.latitude)
                RouteSession.lastFix = at
                val route = RouteSession.route
                if (route != null) {
                    val progress = RoadRouter.progress(route, at)
                    RouteSession.update(progress)
                    followRoute(progress)
                }
            } else {
                centerCamera(location.latitude, location.longitude, zoom = null, animate = true)
            }
        }
    }

    private fun userLocationArrowBitmap(): Bitmap {
        val density = resources.displayMetrics.density
        val size = (28 * density).toInt()
        val bitmap = createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = size / 2f

        val path = Path().apply {
            moveTo(cx, 2f * density)
            lineTo(cx + 8f * density, size - 4f * density)
            lineTo(cx, size - 8f * density)
            lineTo(cx - 8f * density, size - 4f * density)
            close()
        }

        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * density
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(path, stroke)

        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF3B82F6.toInt()
            style = Paint.Style.FILL
        }
        canvas.drawPath(path, fill)

        return bitmap
    }

    private fun setupUserLocationLayers(style: Style) {
        if (style.getSource(USER_LOCATION_SOURCE) != null) return
        if (style.getImage(USER_LOCATION_ARROW_IMAGE) == null) {
            style.addImage(USER_LOCATION_ARROW_IMAGE, userLocationArrowBitmap())
        }
        val emptySource = GeoJsonSource(USER_LOCATION_SOURCE, FeatureCollection.fromFeatures(emptyList()))
        style.addSource(emptySource)

        // The user position is a bare navigation triangle that rotates with
        // heading, without the old dot or accuracy ring around it.
        val arrowLayer = SymbolLayer(USER_LOCATION_ARROW_LAYER, USER_LOCATION_SOURCE).withProperties(
            PropertyFactory.iconImage(USER_LOCATION_ARROW_IMAGE),
            PropertyFactory.iconRotate(Expression.get("bearing")),
            PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
            PropertyFactory.iconSize(0.9f),
        )

        style.addLayer(arrowLayer)
    }

    private fun updateUserLocationMarker() {
        val loc = lastLocation ?: return
        val style = maplibreMap?.style ?: return
        setupUserLocationLayers(style)

        val point = Point.fromLngLat(loc.longitude, loc.latitude)
        val feature = Feature.fromGeometry(point).apply {
            val b = if (!lastAzimuth.isNaN()) lastAzimuth else (if (loc.hasBearing()) loc.bearing else 0f)
            addNumberProperty("bearing", b)
        }
        val collection = FeatureCollection.fromFeatures(listOf(feature))
        (style.getSource(USER_LOCATION_SOURCE) as? GeoJsonSource)?.setGeoJson(collection)
    }

    private fun onGpsPin() {
        centerOnNextFix = false
        captureGpsPin()
    }

    private fun onLocate() {
        userMovedMap = false
        if (RouteSession.active) RouteSession.following = true
        if (!gpsProviderOn()) {
            centerOnSavedOrMiddle(getString(R.string.map_start_middle))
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
        val saved = getLastCameraPosition()
        val zoom = saved?.zoom ?: archiveZoom
        val baseLat = saved?.target?.latitude ?: archiveLat
        val baseLon = saved?.target?.longitude ?: archiveLon
        if (!gpsProviderOn()) {
            centerCamera(baseLat, baseLon, zoom, animate = false)
            if (announce) showDetails(getString(R.string.map_start_middle))
            return
        }
        if (!hasLocationPermission()) {
            centerCamera(baseLat, baseLon, zoom, animate = false)
            centerOnNextFix = true
            locationPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            return
        }
        val manager = getSystemService(LocationManager::class.java)
        val fix = lastLocation ?: manager?.let { locationManager ->
            lastKnownFix(locationManager, LocationManager.GPS_PROVIDER)
                ?: lastKnownFix(locationManager, LocationManager.NETWORK_PROVIDER)
        }
        if (fix != null && !userMovedMap) {
            noteHeadingFix(fix)
            centerCamera(fix.latitude, fix.longitude, zoom, animate = false)
            if (announce) showDetails(getString(R.string.map_start_gps))
        } else {
            centerCamera(baseLat, baseLon, zoom, animate = false)
            if (announce) showDetails(getString(R.string.map_gps_waiting))
        }
        startContinuousLocationUpdates()
    }

    private fun saveLastCameraPosition() {
        val pos = maplibreMap?.cameraPosition ?: return
        val target = pos.target ?: return
        val lat = target.latitude
        val lon = target.longitude
        val zoom = pos.zoom
        if (lat == 0.0 && lon == 0.0) return
        getSharedPreferences(PREF_MAP_STATE, Context.MODE_PRIVATE).edit()
            .putLong(KEY_LAST_LAT, java.lang.Double.doubleToRawLongBits(lat))
            .putLong(KEY_LAST_LON, java.lang.Double.doubleToRawLongBits(lon))
            .putFloat(KEY_LAST_ZOOM, zoom.toFloat())
            .putBoolean(KEY_HAS_LAST_POS, true)
            .apply()
    }

    private fun getLastCameraPosition(): CameraPosition? {
        val prefs = getSharedPreferences(PREF_MAP_STATE, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_HAS_LAST_POS, false)) return null
        val lat = java.lang.Double.longBitsToDouble(prefs.getLong(KEY_LAST_LAT, 0L))
        val lon = java.lang.Double.longBitsToDouble(prefs.getLong(KEY_LAST_LON, 0L))
        val zoom = prefs.getFloat(KEY_LAST_ZOOM, 10f).toDouble()
        return CameraPosition.Builder().target(LatLng(lat, lon)).zoom(zoom).build()
    }

    private fun centerOnSavedOrMiddle(message: String?) {
        val saved = getLastCameraPosition()
        val target = saved?.target
        if (target != null) {
            centerCamera(target.latitude, target.longitude, saved.zoom)
        } else {
            centerCamera(archiveLat, archiveLon, archiveZoom)
        }
        if (message != null) showDetails(message)
    }

    private fun gpsProviderOn(): Boolean {
        val manager = getSystemService(LocationManager::class.java) ?: return false
        return runCatching { manager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(defaultValue = false)
    }

    private fun requestGpsCenter(respectPan: Boolean, announce: Boolean = true) {
        val manager = getSystemService(LocationManager::class.java)
        if (manager == null || !gpsProviderOn() || !hasLocationPermission()) {
            centerOnSavedOrMiddle(if (announce) getString(R.string.map_start_middle) else null)
            return
        }
        startContinuousLocationUpdates()
        val fix = lastLocation ?: lastKnownFix(manager, LocationManager.GPS_PROVIDER)
            ?: lastKnownFix(manager, LocationManager.NETWORK_PROVIDER)
        if (fix != null && !(respectPan && userMovedMap)) {
            noteHeadingFix(fix)
            centerCamera(fix.latitude, fix.longitude, zoom = null, animate = true)
            if (announce) showDetails(getString(R.string.map_start_gps))
            return
        }
        if (announce) showDetails(getString(R.string.map_gps_waiting))
    }

    private fun captureGpsPin() {
        if (!hasLocationPermission()) {
            pendingGpsPinRequest = true
            locationPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            return
        }
        val fix = lastLocation
        val now = System.currentTimeMillis()
        if (fix != null && (now - fix.time < 10_000L)) {
            noteHeadingFix(fix)
            offerGpsPin(fix)
        } else {
            showDetails(getString(R.string.map_gps_waiting))
            pendingGpsPinOffer = true
            startContinuousLocationUpdates()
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

    @SuppressLint("MissingPermission")
    private fun lastKnownFix(manager: LocationManager, provider: String): Location? {
        return runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
        return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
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

        private const val USER_LOCATION_SOURCE = "user-location-source"
        private const val USER_LOCATION_ARROW_LAYER = "user-location-arrow-layer"
        private const val USER_LOCATION_ARROW_IMAGE = "user-location-arrow-icon"

        private const val PREF_MAP_STATE = "map_prefs"
        private const val KEY_LAST_LAT = "last_lat"
        private const val KEY_LAST_LON = "last_lon"
        private const val KEY_LAST_ZOOM = "last_zoom"
        private const val KEY_HAS_LAST_POS = "has_last_position"

        fun createIntent(context: Context, isRedFilterActive: Boolean, mapPath: String? = null): Intent {
            return Intent(context, MapViewerActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
                mapPath?.let { putExtra(EXTRA_MAP_PATH, it) }
            }
        }

    }
}
