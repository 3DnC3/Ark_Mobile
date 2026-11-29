package com.example.arkmobile.map

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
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
    private lateinit var memoryRepository: MapMemoryRepository
    private lateinit var tacticalMapView: TacticalMapView
    private var isRedFilterActive = false
    private var rasterReader: MbTilesReader? = null
    private var mbZoom: Int? = null
    private var openMapFile: File? = null
    private var regions: List<MapRegion> = emptyList()
    private val visibleLayers = MapLayer.entries.toMutableSet()
    private val regionOrder = compareByDescending<MapRegion> { it.poc }
        .thenBy { region ->
            when (region.kind) {
                "state" -> 0
                "district" -> 1
                else -> 2
            }
        }
        .thenBy { it.name }
    private var gpsCancel: CancellationSignal? = null
    private var gpsListener: LocationListener? = null

    private val locationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) captureGpsPin() else showDetails(getString(R.string.map_gps_permission))
    }

    @Volatile
    private var loadGeneration = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_map_viewer)

        mapManager = OfflineMapManager(this)
        memoryRepository = MapMemoryRepository(applicationContext)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false)

        setupUI()
        applyThemeColors()
        reloadPins()
        loadRegions()

        val requested = intent.getStringExtra(EXTRA_MAP_PATH)
        if (requested != null) {
            openLocalMap(File(requested))
        } else {
            loadDefaultOrFirstMap()
        }
    }

    override fun onDestroy() {
        stopGpsUpdates()
        loadGeneration += 1
        val reader = rasterReader
        rasterReader = null
        reader?.close()
        if (::memoryRepository.isInitialized) memoryRepository.close()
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
        findViewById<MaterialButton>(R.id.btn_map_layers).setOnClickListener { showLayerDialog() }
        findViewById<MaterialButton>(R.id.btn_map_memory).setOnClickListener { showMemoryDialog() }
        findViewById<MaterialButton>(R.id.btn_map_gps).setOnClickListener { onGpsPin() }
        findViewById<MaterialButton>(R.id.btn_map_regions).setOnClickListener { showRegionsDialog() }
        findViewById<MaterialButton>(R.id.btn_map_remove).setOnClickListener { confirmRemoveMap() }
        tacticalMapView.setVisibleLayers(visibleLayers)
        tacticalMapView.setOnMapTapListener { point ->
            showDetails(getString(R.string.map_tap_coordinates, point.latitude, point.longitude))
            showPinEditor(
                existing = null,
                latitude = point.latitude,
                longitude = point.longitude,
                source = MapMemoryPin.SOURCE_MAP_TAP,
                accuracy = null,
            )
        }
        updateRemoveButton()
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
            showDetails(getString(R.string.map_empty_hint))
            return
        }
        openLocalMap(mapFiles[0])
    }

    private fun openLocalMap(file: File) {
        if (!file.isFile) {
            showDetails("Map file was not found: ${file.name}")
            return
        }
        openMapFile = file
        updateRemoveButton()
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
            info.bounds?.let { tacticalMapView.setViewport(it, resetTransform = true) }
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
        val controlIds = intArrayOf(
            R.id.btn_map_layers,
            R.id.btn_map_memory,
            R.id.btn_map_gps,
            R.id.btn_map_regions,
            R.id.btn_map_remove,
        )
        for (id in controlIds) {
            val button = findViewById<MaterialButton>(id)
            button.setTextColor(accentColor)
            button.strokeColor = ColorStateList.valueOf(accentColor)
        }

        val cardMapInfo = findViewById<MaterialCardView>(R.id.card_map_info)
        cardMapInfo.setCardBackgroundColor(cardBgColor)
        cardMapInfo.strokeColor = cardStrokeColor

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
        if (!::tacticalMapView.isInitialized || !::memoryRepository.isInitialized) return
        tacticalMapView.setMemoryPins(memoryRepository.getAllPins())
    }

    private fun updateRemoveButton() {
        val file = openMapFile
        findViewById<MaterialButton>(R.id.btn_map_remove).isEnabled =
            file != null && mapManager.canDeleteImportedMap(file)
    }

    private fun showLayerDialog() {
        val labels = MapLayer.entries.map { getString(it.labelRes) }.toTypedArray()
        val checked = MapLayer.entries.map { it in visibleLayers }.toBooleanArray()
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.map_layers_title)
            .setMessage(R.string.map_flow_disclaimer)
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                val layer = MapLayer.entries[which]
                if (isChecked) visibleLayers += layer else visibleLayers -= layer
                tacticalMapView.setVisibleLayers(visibleLayers)
            }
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
                tacticalMapView.centerOn(pin.latitude, pin.longitude)
            }
            .setNeutralButton(R.string.map_pin_edit) { _, _ ->
                showPinEditor(pin, pin.latitude, pin.longitude, pin.source, pin.accuracyMeters)
            }
            .setNegativeButton(R.string.map_pin_delete) { _, _ -> confirmDeletePin(pin) }
            .create()
        dialog.setOnShowListener { styleDialog(dialog) }
        dialog.show()
    }

    private fun showPinEditor(
        existing: MapMemoryPin?,
        latitude: Double,
        longitude: Double,
        source: String,
        accuracy: Float?,
    ) {
        val view = layoutInflater.inflate(R.layout.dialog_map_pin, null)
        val coords = view.findViewById<TextView>(R.id.tv_pin_coords)
        val title = view.findViewById<EditText>(R.id.edit_pin_title)
        val notes = view.findViewById<EditText>(R.id.edit_pin_notes)
        coords.text = formatPinCoords(latitude, longitude, accuracy)
        title.setText(existing?.title.orEmpty())
        notes.setText(existing?.notes.orEmpty())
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
                releaseRaster()
                tacticalMapView.clearOverlay()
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
        if (!hasLocationPermission()) {
            locationPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            return
        }
        captureGpsPin()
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
        val last = manager.getLastKnownLocation(provider)
        if (last != null) {
            offerGpsPin(last)
            return
        }
        showDetails(getString(R.string.map_gps_waiting))
        stopGpsUpdates()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val cancel = CancellationSignal()
            gpsCancel = cancel
            manager.getCurrentLocation(provider, cancel, mainExecutor) { location ->
                if (location == null) showDetails(getString(R.string.map_gps_unavailable))
                else offerGpsPin(location)
            }
        } else {
            val listener = LocationListener { location ->
                stopGpsUpdates()
                offerGpsPin(location)
            }
            gpsListener = listener
            @Suppress("DEPRECATION")
            manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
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
        gpsCancel?.cancel()
        gpsCancel = null
        val listener = gpsListener ?: return
        gpsListener = null
        if (!hasLocationPermission()) return
        getSystemService(LocationManager::class.java)?.removeUpdates(listener)
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
        return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
    }

    private fun showRegionsDialog() {
        ensureRegions { loaded ->
            val view = layoutInflater.inflate(R.layout.dialog_map_list, null)
            val search = view.findViewById<EditText>(R.id.edit_map_search)
            val list = view.findViewById<ListView>(R.id.list_map_rows)
            val empty = view.findViewById<TextView>(R.id.tv_map_list_empty)
            var shown = loaded
            fun render(query: String) {
                val trimmed = query.trim()
                shown = loaded.filter { region ->
                    trimmed.isEmpty() ||
                        region.name.contains(trimmed, ignoreCase = true) ||
                        region.id.contains(trimmed, ignoreCase = true)
                }.sortedWith(regionOrder)
                list.adapter = ArrayAdapter(
                    this,
                    R.layout.item_map_line,
                    android.R.id.text1,
                    shown.map(::regionLine),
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
                .setTitle(R.string.map_regions_title)
                .setView(view)
                .setNegativeButton(android.R.string.cancel, null)
                .create()
            list.setOnItemClickListener { _, _, position, _ ->
                val region = shown.getOrNull(position) ?: return@setOnItemClickListener
                dialog.dismiss()
                onRegionChosen(region)
            }
            dialog.setOnShowListener { styleDialog(dialog) }
            dialog.show()
        }
    }

    private fun onRegionChosen(region: MapRegion) {
        tacticalMapView.setViewport(region.bounds, resetTransform = true)
        val canDownload = MapRegionDownloads.spec(region) != null
        val message = regionMessage(region, canDownload)
        showDetails(message)
        val builder = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(region.name)
            .setMessage(message)
            .setNegativeButton(android.R.string.cancel, null)
        if (!region.sampleAsset.isNullOrBlank()) {
            builder.setPositiveButton(R.string.map_region_open_sample) { _, _ -> openRegionSample(region) }
        }
        if (canDownload) {
            builder.setNeutralButton(R.string.map_region_download) { _, _ ->
                if (MapRegionDownloads.start(this, region)) {
                    showDetails(getString(R.string.map_region_download_started, region.name))
                } else {
                    showDetails(getString(R.string.map_region_no_url))
                }
            }
        }
        val dialog = builder.create()
        dialog.setOnShowListener { styleDialog(dialog) }
        dialog.show()
    }

    private fun openRegionSample(region: MapRegion) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { mapManager.installBundledSample(region) }
            val file = result.getOrElse { error ->
                showDetails(error.message ?: getString(R.string.map_region_sample_failed))
                return@launch
            }
            openLocalMap(file)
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

    private fun regionMessage(region: MapRegion, canDownload: Boolean): String {
        val bounds = region.bounds
        val base = getString(
            R.string.map_region_bounds,
            bounds.minLatitude,
            bounds.maxLatitude,
            bounds.minLongitude,
            bounds.maxLongitude,
        )
        if (canDownload || !region.sampleAsset.isNullOrBlank()) return base
        return base + "\n" + getString(R.string.map_region_no_url)
    }

    private fun regionLine(region: MapRegion): String {
        val badge = if (region.poc) getString(R.string.map_region_poc) else region.kind
        return "${region.name}\n${region.id} · $badge"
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
