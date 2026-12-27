package com.example.arkmobile.shared.offline

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.arkmobile.shared.launchBackground
import com.example.arkmobile.shared.map.LonLatBounds
import com.example.arkmobile.shared.map.MapHeading
import com.example.arkmobile.shared.map.PmTiles
import com.example.arkmobile.shared.map.ProtomapsStyle
import com.example.arkmobile.shared.map.ProtomapsTransfer
import com.example.arkmobile.shared.onUi
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import java.io.File
import kotlin.concurrent.Volatile

private val layerGroups = listOf(
    listOf("road-highway", "road-major", "road-minor"),
    listOf("buildings"),
    listOf("water-fill", "water-line"),
    listOf("rail"),
    emptyList(),
    listOf("places"),
    listOf("road-path"),
    emptyList(),
)

private class MapFiles(private val appContext: Context) {
    val dir = File(appContext.filesDir, "maps").apply { mkdirs() }
    val memory = File(dir, "memory.json")
    @Volatile var cancel = false

    fun newest(): String? = dir.listFiles().orEmpty()
        .filter { it.isFile && it.name.startsWith("protomaps-") && it.name.endsWith(".pmtiles") }
        .maxByOrNull { it.lastModified() }
        ?.absolutePath

    fun loadPins(): List<SavedPin> {
        if (!memory.isFile) return emptyList()
        return runCatching {
            val array = JSONArray(memory.readText())
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    add(
                        SavedPin(
                            obj.getString("id"),
                            obj.optString("title"),
                            obj.optString("notes"),
                            obj.getDouble("lat"),
                            obj.getDouble("lon"),
                            obj.optBoolean("gps"),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun savePins(pins: List<SavedPin>) {
        val array = JSONArray()
        pins.forEach { pin ->
            array.put(
                JSONObject()
                    .put("id", pin.id)
                    .put("title", pin.title)
                    .put("notes", pin.notes)
                    .put("lat", pin.lat)
                    .put("lon", pin.lon)
                    .put("gps", pin.gps),
            )
        }
        val temp = File(dir, "memory.json.tmp")
        temp.writeText(array.toString())
        if (!temp.renameTo(memory)) {
            temp.copyTo(memory, overwrite = true)
            temp.delete()
        }
    }

    fun regions(): List<MapRegionChoice> {
        val json = appContext.assets.open("map_regions.json").bufferedReader().use { it.readText() }
        val rows = JSONObject(json).getJSONArray("regions")
        return buildList {
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                if (row.optString("kind") == "multi") continue
                add(
                    MapRegionChoice(
                        row.getString("id"),
                        row.getString("name"),
                        row.getDouble("minLongitude"),
                        row.getDouble("minLatitude"),
                        row.getDouble("maxLongitude"),
                        row.getDouble("maxLatitude"),
                    ),
                )
            }
        }
    }

    fun download(region: MapRegionChoice, onProgress: (Long, Long) -> Unit) {
        val dest = File(dir, "protomaps-${region.id.lowercase()}.pmtiles")
        if (dest.isFile && dest.length() > 0L) return
        val url = ProtomapsTransfer.latestArchiveUrl()
        ProtomapsTransfer.extract(
            url,
            LonLatBounds(region.west, region.south, region.east, region.north),
            dest,
            { cancel },
        ) { stage, written, total ->
            if (stage == "Downloading" && total > 0L) onProgress(written, total)
        }
    }
}

@Composable
actual fun rememberMapSession(): MapSession {
    val context = LocalContext.current
    val files = remember(context) { MapFiles(context.applicationContext) }
    val session = remember(files) {
        MapSession().apply {
            pins.addAll(files.loadPins())
            regions.addAll(files.regions())
            archive = files.newest()
            saver = { files.savePins(it) }
        }
    }
    SideEffect {
        session.downloader = { region ->
            launchBackground {
                onUi {
                    session.busy = true
                    session.downloadProgress = 0f
                    session.info = region.name
                }
                val message = runCatching {
                    files.download(region) { written, total ->
                        onUi {
                            session.downloadProgress = (written.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        }
                    }
                }.exceptionOrNull()?.message
                onUi {
                    session.busy = false
                    session.downloadProgress = null
                    session.archive = files.newest()
                    session.pinTick += 1
                    session.info = message ?: region.name
                }
            }
        }
    }
    return session
}

@Composable
actual fun MapPane(session: MapSession) {
    val context = LocalContext.current
    val activity = context as? androidx.activity.ComponentActivity
    if (activity == null) return
    val mapView = remember(context) {
        MapLibre.getInstance(context.applicationContext)
        MapView(context)
    }
    val mapState = remember { mutableStateOf<MapLibreMap?>(null) }
    val listening = remember { mutableStateOf(false) }
    val manager = remember(context) { context.getSystemService(LocationManager::class.java) }
    var locationGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            locationGranted = true
            session.locateTick += 1
        }
    }
    LaunchedEffect(locationGranted) {
        if (!locationGranted) return@LaunchedEffect
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                onUi {
                    session.currentLat = location.latitude
                    session.currentLon = location.longitude
                }
            }
            override fun onProviderDisabled(provider: String) = Unit
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
        }
        runCatching { manager.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull()?.let(listener::onLocationChanged)
        runCatching { manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull()?.let(listener::onLocationChanged)
        runCatching { manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1500L, 0f, listener) }
        runCatching { manager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 3000L, 0f, listener) }
        try {
            kotlinx.coroutines.awaitCancellation()
        } finally {
            manager.removeUpdates(listener)
        }
    }
    DisposableEffect(activity, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> {
                    mapState.value?.let { saveLastCameraPosition(context, it) }
                    mapView.onPause()
                }
                Lifecycle.Event.ON_STOP -> {
                    mapState.value?.let { saveLastCameraPosition(context, it) }
                    mapView.onStop()
                }
                else -> Unit
            }
        }
        activity.lifecycle.addObserver(observer)
        mapView.getMapAsync { map ->
            mapState.value = map
            map.uiSettings.isLogoEnabled = false
            map.uiSettings.isAttributionEnabled = false
            applyStyle(map, session)
            map.addOnMapClickListener { latLng ->
                onUi { onMapTap(session, latLng.latitude, latLng.longitude) }
                true
            }
        }
        onDispose {
            activity.lifecycle.removeObserver(observer)
            mapState.value?.let { saveLastCameraPosition(context, it) }
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }
    val heading = remember(context) {
        MapHeading(
            context.getSystemService(android.hardware.SensorManager::class.java),
            { context.display?.rotation ?: 0 },
        ) { degrees -> onUi { session.headingDegrees = degrees } }
    }
    DisposableEffect(session.headingOn) {
        val started = if (session.headingOn) heading.start() else false
        if (session.headingOn && !started) session.info = "The compass is not available."
        if (!session.headingOn) heading.stop()
        onDispose { heading.stop() }
    }
    LaunchedEffect(session.zoomTick) {
        val map = mapState.value ?: return@LaunchedEffect
        if (session.zoomTick > 0) map.animateCamera(CameraUpdateFactory.zoomIn())
        if (session.zoomTick < 0) map.animateCamera(CameraUpdateFactory.zoomOut())
    }
    LaunchedEffect(session.archive, session.pinTick) {
        val map = mapState.value ?: return@LaunchedEffect
        map.getStyle { style ->
            drawPins(style, session.pins)
            applyLayers(style, session.layers)
        }
    }
    LaunchedEffect(session.locateTick, session.gpsPinTick) {
        if (session.locateTick == 0 && session.gpsPinTick == 0) return@LaunchedEffect
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            permission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            return@LaunchedEffect
        }
        locationGranted = true
        if (listening.value) return@LaunchedEffect
        listening.value = true
        val save = session.gpsPinTick > session.locateTick
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                manager.removeUpdates(this)
                listening.value = false
                onUi {
                    session.currentLat = location.latitude
                    session.currentLon = location.longitude
                    val map = mapState.value
                    map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(location.latitude, location.longitude), 14.0))
                    if (save) onMapTap(session, location.latitude, location.longitude, gps = true)
                }
            }
            override fun onProviderDisabled(provider: String) {
                manager.removeUpdates(this)
                listening.value = false
            }
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
        }
        val last = runCatching { manager.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull()
        if (last != null) listener.onLocationChanged(last) else {
            runCatching {
                manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener)
            }.onFailure {
                listening.value = false
                session.info = "The GPS fix is not available."
            }
        }
    }
    AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
    LaunchedEffect(session.measureTick, session.measuring) {
        val map = mapState.value ?: return@LaunchedEffect
        map.getStyle { style -> drawMeasure(style, session) }
    }
    LaunchedEffect(session.archive) {
        val map = mapState.value ?: return@LaunchedEffect
        applyStyle(map, session)
    }
}

private const val PREF_MAP_STATE = "map_prefs"
private const val KEY_LAST_LAT = "last_lat"
private const val KEY_LAST_LON = "last_lon"
private const val KEY_LAST_ZOOM = "last_zoom"
private const val KEY_HAS_LAST_POS = "has_last_position"

private fun saveLastCameraPosition(context: Context, map: MapLibreMap) {
    val pos = map.cameraPosition ?: return
    val target = pos.target ?: return
    val lat = target.latitude
    val lon = target.longitude
    val zoom = pos.zoom
    if (lat == 0.0 && lon == 0.0) return
    context.getSharedPreferences(PREF_MAP_STATE, Context.MODE_PRIVATE).edit()
        .putLong(KEY_LAST_LAT, java.lang.Double.doubleToRawLongBits(lat))
        .putLong(KEY_LAST_LON, java.lang.Double.doubleToRawLongBits(lon))
        .putFloat(KEY_LAST_ZOOM, zoom.toFloat())
        .putBoolean(KEY_HAS_LAST_POS, true)
        .apply()
}

private fun getLastCameraPosition(context: Context): CameraPosition? {
    val prefs = context.getSharedPreferences(PREF_MAP_STATE, Context.MODE_PRIVATE)
    if (!prefs.getBoolean(KEY_HAS_LAST_POS, false)) return null
    val lat = java.lang.Double.longBitsToDouble(prefs.getLong(KEY_LAST_LAT, 0L))
    val lon = java.lang.Double.longBitsToDouble(prefs.getLong(KEY_LAST_LON, 0L))
    val zoom = prefs.getFloat(KEY_LAST_ZOOM, 10f).toDouble()
    return CameraPosition.Builder().target(LatLng(lat, lon)).zoom(zoom).build()
}

private fun applyStyle(map: MapLibreMap, session: MapSession) {
    val archive = session.archive
    val file = archive?.let { File(it) }?.takeIf { it.isFile }
    val archives = file?.parentFile?.listFiles().orEmpty()
        .filter { it.isFile && it.name.startsWith("protomaps-") && it.name.endsWith(".pmtiles") && it.length() > 0L }
        .sortedBy { it.name }
    val loaded = if (file != null) archives.ifEmpty { listOf(file) } else emptyList()
    val json = if (loaded.isEmpty()) ProtomapsStyle.empty() else ProtomapsStyle.forFiles(loaded)
    map.setStyle(Style.Builder().fromJson(json)) { style ->
        val saved = getLastCameraPosition(map.context)
        if (saved != null) {
            map.cameraPosition = saved
        } else if (file != null) {
            runCatching {
                val bytes = ByteArray(PmTiles.HEADER_BYTES)
                file.inputStream().use { it.read(bytes) }
                val header = PmTiles.readHeader(bytes)
                map.cameraPosition = CameraPosition.Builder()
                    .target(LatLng(header.centerLat, header.centerLon))
                    .zoom(header.centerZoom.toDouble().coerceAtLeast(4.0))
                    .build()
            }
        }
        map.addOnCameraIdleListener {
            saveLastCameraPosition(map.context, map)
        }
        val bitmap = Bitmap.createBitmap(48, 64, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.parseColor("#D32F2F")
        canvas.drawCircle(24f, 18f, 12f, paint)
        canvas.drawRect(21f, 24f, 27f, 58f, paint)
        style.addImage("ark-pin", bitmap)
        val measureBitmap = Bitmap.createBitmap(48, 64, Bitmap.Config.ARGB_8888)
        val measureCanvas = Canvas(measureBitmap)
        val measurePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        measurePaint.color = Color.parseColor("#FFD400")
        measureCanvas.drawCircle(24f, 18f, 12f, measurePaint)
        measureCanvas.drawRect(21f, 24f, 27f, 58f, measurePaint)
        style.addImage("ark-measure-pin", measureBitmap)
        drawPins(style, session.pins)
        drawMeasure(style, session)
        applyLayers(style, session.layers)
    }
}

private fun drawPins(style: Style, pins: List<SavedPin>) {
    val json = buildString {
        append("""{"type":"FeatureCollection","features":[""")
        pins.forEachIndexed { index, pin ->
            if (index > 0) append(',')
            append("""{"type":"Feature","properties":{"pinId":"${pin.id}"},"geometry":{"type":"Point","coordinates":[${pin.lon},${pin.lat}]}}""")
        }
        append("]}")
    }
    val existing = style.getSourceAs<GeoJsonSource>("memory-pins")
    if (existing == null) {
        style.addSource(GeoJsonSource("memory-pins", json))
        style.addLayer(
            SymbolLayer("memory-pins-layer", "memory-pins").withProperties(
                PropertyFactory.iconImage("ark-pin"),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                PropertyFactory.iconAllowOverlap(true),
            ),
        )
    } else {
        existing.setGeoJson(json)
    }
}

private fun drawMeasure(style: Style, session: MapSession) {
    val points = buildList {
        if (session.measuring) {
            val aLat = session.aLat
            val aLon = session.aLon
            if (aLat != null && aLon != null) add(aLat to aLon)
            val bLat = session.bLat
            val bLon = session.bLon
            if (bLat != null && bLon != null) add(bLat to bLon)
        }
    }
    val json = buildString {
        append("""{"type":"FeatureCollection","features":[""")
        points.forEachIndexed { index, (lat, lon) ->
            if (index > 0) append(',')
            append("""{"type":"Feature","properties":{},"geometry":{"type":"Point","coordinates":[$lon,$lat]}}""")
        }
        append("]}")
    }
    val existing = style.getSourceAs<GeoJsonSource>("measure-points")
    if (existing == null) {
        style.addSource(GeoJsonSource("measure-points", json))
        style.addLayer(
            SymbolLayer("measure-points-layer", "measure-points").withProperties(
                PropertyFactory.iconImage("ark-measure-pin"),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                PropertyFactory.iconAllowOverlap(true),
            ),
        )
    } else {
        existing.setGeoJson(json)
    }
}

private fun applyLayers(style: Style, layers: Map<Int, Boolean>) {
    layerGroups.forEachIndexed { index, ids ->
        val visible = layers[index] != false
        val value = if (visible) Property.VISIBLE else Property.NONE
        ids.forEach { id ->
            style.getLayer(id)?.setProperties(PropertyFactory.visibility(value))
            var suffix = 1
            while (true) {
                val layer = style.getLayer("$id@$suffix") ?: break
                layer.setProperties(PropertyFactory.visibility(value))
                suffix += 1
            }
        }
    }
}

private fun onMapTap(session: MapSession, lat: Double, lon: Double, gps: Boolean = false) {
    if (session.measuring && !gps) {
        if (session.aLat == null || session.bLat != null) {
            session.aLat = lat
            session.aLon = lon
            session.bLat = null
            session.bLon = null
            session.measureText = ""
            session.measureTick += 1
        } else {
            session.bLat = lat
            session.bLon = lon
            val meters = haversineMeters(session.aLat ?: lat, session.aLon ?: lon, lat, lon)
            session.measureText = formatDistance(meters, session.miles)
            session.measureTick += 1
        }
        return
    }
    session.pinDraft = PinDraft(lat, lon, gps)
}
