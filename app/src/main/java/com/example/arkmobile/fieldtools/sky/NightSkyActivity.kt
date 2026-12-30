package com.example.arkmobile.fieldtools.sky

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.arkmobile.R
import com.example.arkmobile.fieldtools.FieldToolActivity
import com.example.arkmobile.fieldtools.FieldToolScaffold
import com.example.arkmobile.fieldtools.LocationFix
import com.example.arkmobile.fieldtools.coords.Coordinates
import java.util.Locale
import kotlin.math.min
import kotlin.time.Duration.Companion.seconds

enum class SkyCategory(val label: String, val defaultEnabled: Boolean) {
    PLANETS("Planets (Mercury, Venus, Mars, Jupiter, Saturn)", true),
    STARS("Stars (Catalog)", true),
    NAVIGATION("Navigation Stars & Constellations", true),
    MOON("Moon (Phase & Illumination)", true),
    METEOR_SHOWERS("Meteor Showers (Radiants)", false),
    SATELLITES("Satellites & ISS", false),
    REFERENCE_LINES("Celestial Reference Lines", false),
}

class NightSkyActivity : FieldToolActivity(), SensorEventListener {
    private val axes = mutableStateOf<SkyAxes?>(null)
    private val sensorsAvailable = mutableStateOf(false)
    private val compassWeak = mutableStateOf(false)
    private val rotation = FloatArray(9)
    private val accel = FloatArray(3)
    private val magnet = FloatArray(3)
    private var haveAccel = false
    private var haveMagnet = false
    private var useRotationVector = false
    private var registered = false
    private var wantSensors = false

    private lateinit var prefs: SharedPreferences

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("night_sky_filters", MODE_PRIVATE)

        val manager = getSystemService(SensorManager::class.java)
        val rotationSensor = manager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val accelSensor = manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val magnetSensor = manager?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        useRotationVector = rotationSensor != null
        sensorsAvailable.value = rotationSensor != null || (accelSensor != null && magnetSensor != null)

        setToolContent {
            NightSkyScreen(
                prefs = prefs,
                sensorsAvailable = sensorsAvailable.value,
                compassWeak = compassWeak.value,
                axes = { axes.value },
                onSensors = { enabled -> setSkySensors(enabled) },
                onBack = { finish() },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        if (wantSensors) registerSensors()
    }

    override fun onPause() {
        unregisterSensors()
        super.onPause()
    }

    fun setSkySensors(enabled: Boolean) {
        wantSensors = enabled
        if (enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            registerSensors()
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            unregisterSensors()
        }
    }

    private fun registerSensors() {
        if (registered || !wantSensors) return
        val manager = getSystemService(SensorManager::class.java) ?: return
        val delay = SensorManager.SENSOR_DELAY_UI
        if (useRotationVector) {
            val sensor = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: return
            manager.registerListener(this, sensor, delay)
        } else {
            val accelSensor = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
            val magnetSensor = manager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) ?: return
            manager.registerListener(this, accelSensor, delay)
            manager.registerListener(this, magnetSensor, delay)
        }
        registered = true
    }

    private fun unregisterSensors() {
        if (!registered) return
        getSystemService(SensorManager::class.java)?.unregisterListener(this)
        registered = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        val ready = if (useRotationVector) {
            if (event.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return
            SensorManager.getRotationMatrixFromVector(rotation, event.values)
            true
        } else {
            when (event.sensor.type) {
                Sensor.TYPE_ACCELEROMETER -> {
                    System.arraycopy(event.values, 0, accel, 0, 3)
                    haveAccel = true
                }
                Sensor.TYPE_MAGNETIC_FIELD -> {
                    System.arraycopy(event.values, 0, magnet, 0, 3)
                    haveMagnet = true
                }
            }
            haveAccel && haveMagnet && SensorManager.getRotationMatrix(rotation, null, accel, magnet)
        }
        if (event.sensor.type == Sensor.TYPE_ROTATION_VECTOR || event.sensor.type == Sensor.TYPE_MAGNETIC_FIELD) {
            val weak = event.accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE
            if (compassWeak.value != weak) compassWeak.value = weak
        }
        if (!ready) return
        axes.value = SkyMath.axesFromRotation(rotation, displayRotation())
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (sensor?.type == Sensor.TYPE_ROTATION_VECTOR || sensor?.type == Sensor.TYPE_MAGNETIC_FIELD) {
            val weak = accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE
            if (compassWeak.value != weak) compassWeak.value = weak
        }
    }

    private fun displayRotation(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.rotation ?: android.view.Surface.ROTATION_0
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.rotation
        }
    }
}

private enum class SkyPage(val label: String) { Sky("Sky"), Chart("Chart"), Guide("Guide") }

@Composable
private fun NightSkyScreen(
    prefs: SharedPreferences,
    sensorsAvailable: Boolean,
    compassWeak: Boolean,
    axes: () -> SkyAxes?,
    onSensors: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var page by remember { mutableIntStateOf(0) }
    var latitudeText by remember { mutableStateOf("") }
    var longitudeText by remember { mutableStateOf("") }
    var useDeviceTime by remember { mutableStateOf(true) }
    var year by remember { mutableStateOf("") }
    var month by remember { mutableStateOf("") }
    var day by remember { mutableStateOf("") }
    var hour by remember { mutableStateOf("") }
    var minute by remember { mutableStateOf("") }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var status by remember { mutableStateOf("Enter a location, or use this phone's location.") }
    var showFilterDialog by remember { mutableStateOf(false) }
    var selectedObjectInfo by remember { mutableStateOf<Any?>(null) }

    // Filter states persisted in SharedPreferences
    val filters = remember {
        mutableStateMapOf<SkyCategory, Boolean>().apply {
            SkyCategory.entries.forEach { cat ->
                put(cat, prefs.getBoolean(cat.name, cat.defaultEnabled))
            }
        }
    }

    fun saveFilter(cat: SkyCategory, enabled: Boolean) {
        filters[cat] = enabled
        prefs.edit().putBoolean(cat.name, enabled).apply()
    }

    val skyPage = page == SkyPage.Sky.ordinal

    DisposableEffect(skyPage, sensorsAvailable) {
        val listen = skyPage && sensorsAvailable
        onSensors(listen)
        onDispose { onSensors(false) }
    }
    LaunchedEffect(useDeviceTime) {
        if (!useDeviceTime) return@LaunchedEffect
        while (true) {
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(20.seconds)
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            status = "Location permission is off. Enter latitude and longitude."
        } else {
            readLocation(context) { fix, note ->
                if (fix != null) {
                    latitudeText = String.format(Locale.US, "%.5f", fix.latitude)
                    longitudeText = String.format(Locale.US, "%.5f", fix.longitude)
                }
                status = note
            }
        }
    }

    val latitude = latitudeText.toDoubleOrNull()
    val longitude = longitudeText.toDoubleOrNull()
    val pointError = when {
        latitudeText.isBlank() && longitudeText.isBlank() -> null
        latitude == null || longitude == null -> "Enter latitude and longitude in decimal degrees."
        else -> Coordinates.validate(latitude, longitude)
    }
    val utcMillis = if (useDeviceTime) now else overrideMillis(year, month, day, hour, minute)
    val located = pointError == null && latitude != null && longitude != null && utcMillis != null

    FieldToolScaffold(
        title = "Night sky",
        onBack = onBack,
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = skyPage,
                    onClick = { page = SkyPage.Sky.ordinal },
                    label = { Text(SkyPage.Sky.label) },
                )
                FilterChip(
                    selected = page == SkyPage.Chart.ordinal,
                    onClick = { page = SkyPage.Chart.ordinal },
                    label = { Text(SkyPage.Chart.label) },
                )
                FilterChip(
                    selected = showFilterDialog,
                    onClick = { showFilterDialog = true },
                    label = { Text("Objects") },
                )
                FilterChip(
                    selected = page == SkyPage.Guide.ordinal,
                    onClick = { page = SkyPage.Guide.ordinal },
                    label = { Text(SkyPage.Guide.label) },
                )
            }
            when (SkyPage.entries[page]) {
                SkyPage.Guide -> GuidePage(Modifier.weight(1f))
                else -> {
                    val live = skyPage && sensorsAvailable
                    if (located) {
                        SkyCanvas(
                            live = live,
                            latitude = latitude,
                            longitude = longitude,
                            utcMillis = utcMillis,
                            axes = axes,
                            filters = filters,
                            onSelectObject = { obj -> selectedObjectInfo = obj },
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        )
                    } else {
                        Text(
                            "The chart needs a latitude and longitude. It does not guess a location.",
                            modifier = Modifier.padding(horizontal = 16.dp).weight(1f),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Column(
                        Modifier
                            .heightIn(max = 280.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(
                            "A finding aid only. Weather, the date, and compass error all change what you see. This is not a guaranteed navigation fix.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!sensorsAvailable && skyPage) {
                            Text("This phone has no compass, so the sky view uses the fixed chart.")
                        }
                        if (live && compassWeak) {
                            Text("The compass is uncertain. Move the phone in a figure eight, away from metal.")
                        }
                        if (located && latitude >= 0.0) {
                            val polaris = StarCatalog.byId.getValue("polaris")
                            val lst = SkyMath.localSiderealDegrees(utcMillis, longitude)
                            val alt = SkyMath.altAz(polaris.raHours, polaris.decDeg, latitude, lst).altitudeDeg
                            Text("Polaris is about ${alt.toInt()}° above the northern horizon. Latitude is about ${latitude.toInt()}°.")
                        } else if (located) {
                            Text("Polaris is below the horizon this far south. Use the Southern Cross notes in Guide.")
                        }
                        if (pointError != null) Text(pointError, color = MaterialTheme.colorScheme.error)
                        if (!useDeviceTime && utcMillis == null && (year.isNotEmpty() || month.isNotEmpty())) {
                            Text("That date or time is not valid.", color = MaterialTheme.colorScheme.error)
                        }
                        Text(status, style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = latitudeText,
                                onValueChange = { latitudeText = it.take(16) },
                                label = { Text("Latitude") },
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = longitudeText,
                                onValueChange = { longitudeText = it.take(16) },
                                label = { Text("Longitude") },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        TextButton(onClick = {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.ACCESS_FINE_LOCATION,
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) {
                                readLocation(context) { fix, note ->
                                    if (fix != null) {
                                        latitudeText = String.format(Locale.US, "%.5f", fix.latitude)
                                        longitudeText = String.format(Locale.US, "%.5f", fix.longitude)
                                    }
                                    status = note
                                }
                            } else {
                                status = "Location permission is only used to fill in where you are."
                                permission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                            }
                        }) { Text("Use current location") }
                        TextButton(onClick = { useDeviceTime = !useDeviceTime }) {
                            Text(if (useDeviceTime) "Set date and time" else "Use device time")
                        }
                        if (!useDeviceTime) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TimeField(year, { year = it }, "Year", Modifier.weight(1.2f))
                                TimeField(month, { month = it }, "Month", Modifier.weight(1f))
                                TimeField(day, { day = it }, "Day", Modifier.weight(1f))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TimeField(hour, { hour = it }, "Hour", Modifier.weight(1f))
                                TimeField(minute, { minute = it }, "Minute", Modifier.weight(1f))
                            }
                            Text(
                                "The time is this phone's local time zone.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showFilterDialog) {
        AlertDialog(
            onDismissRequest = { showFilterDialog = false },
            title = { Text("Select Sky Objects & Features") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SkyCategory.entries.forEach { cat ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { saveFilter(cat, !(filters[cat] ?: cat.defaultEnabled)) }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = filters[cat] ?: cat.defaultEnabled,
                                onCheckedChange = { saveFilter(cat, it) }
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(cat.label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = {
                            SkyCategory.entries.forEach { saveFilter(it, true) }
                        }) { Text("Select All") }
                        TextButton(onClick = {
                            SkyCategory.entries.forEach { saveFilter(it, false) }
                        }) { Text("Clear All") }
                        TextButton(onClick = {
                            SkyCategory.entries.forEach { saveFilter(it, it.defaultEnabled) }
                        }) { Text("Defaults") }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showFilterDialog = false }) { Text("Close") }
            }
        )
    }

    selectedObjectInfo?.let { obj ->
        ObjectInfoDialog(obj = obj, latitude = latitude ?: 0.0, longitude = longitude ?: 0.0, utcMillis = utcMillis ?: System.currentTimeMillis()) {
            selectedObjectInfo = null
        }
    }
}

data class ObjectDetails(
    val name: String,
    val type: String,
    val constellation: String,
    val magnitude: String,
    val description: String,
    val altAzText: String
)

@Composable
private fun ObjectInfoDialog(obj: Any, latitude: Double, longitude: Double, utcMillis: Long, onDismiss: () -> Unit) {
    val lst = SkyMath.localSiderealDegrees(utcMillis, longitude)

    val details = when (obj) {
        is Star -> {
            val aa = SkyMath.altAz(obj.raHours, obj.decDeg, latitude, lst)
            ObjectDetails(
                name = obj.name.ifEmpty { "Star (${obj.id})" },
                type = "Star",
                constellation = obj.constellation,
                magnitude = "Mag ${obj.mag}",
                description = "Naked-eye catalog star. Right ascension: ${String.format(Locale.US, "%.2fh", obj.raHours)}, Declination: ${String.format(Locale.US, "%.1f°", obj.decDeg)}.",
                altAzText = "Alt: ${String.format(Locale.US, "%.1f°", aa.altitudeDeg)}, Az: ${String.format(Locale.US, "%.1f°", aa.azimuthDeg)}"
            )
        }
        is SkyObject -> {
            val aa = SkyMath.altAz(obj.raHours, obj.decDeg, latitude, lst)
            ObjectDetails(
                name = obj.name,
                type = obj.type,
                constellation = obj.constellation,
                magnitude = "Mag ${obj.mag}",
                description = obj.description,
                altAzText = "Alt: ${String.format(Locale.US, "%.1f°", aa.altitudeDeg)}, Az: ${String.format(Locale.US, "%.1f°", aa.azimuthDeg)}"
            )
        }
        is MeteorShower -> {
            val aa = SkyMath.altAz(obj.radiantRaHours, obj.radiantDecDeg, latitude, lst)
            ObjectDetails(
                name = "${obj.name} Radiant",
                type = "Meteor Shower",
                constellation = "Peak: Month ${obj.peakMonth}, Day ${obj.peakDay}",
                magnitude = "Annual",
                description = obj.description + " Note: The radiant is the apparent origin point in the sky where meteors seem to emanate from, not their physical path.",
                altAzText = "Alt: ${String.format(Locale.US, "%.1f°", aa.altitudeDeg)}, Az: ${String.format(Locale.US, "%.1f°", aa.azimuthDeg)}"
            )
        }
        is SatelliteObj -> {
            val aa = SkyMath.altAz(obj.raHours, obj.decDeg, latitude, lst)
            ObjectDetails(
                name = obj.name,
                type = "Satellite / ISS",
                constellation = "Low Earth Orbit",
                magnitude = "Fast moving",
                description = obj.description,
                altAzText = "Alt: ${String.format(Locale.US, "%.1f°", aa.altitudeDeg)}, Az: ${String.format(Locale.US, "%.1f°", aa.azimuthDeg)}"
            )
        }
        else -> ObjectDetails("Unknown Object", "Celestial Object", "", "", "", "")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(details.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Type: ${details.type}", style = MaterialTheme.typography.bodyMedium)
                if (details.constellation.isNotEmpty()) Text("Constellation / Region: ${details.constellation}", style = MaterialTheme.typography.bodyMedium)
                if (details.magnitude.isNotEmpty()) Text("Brightness: ${details.magnitude}", style = MaterialTheme.typography.bodyMedium)
                if (details.altAzText.isNotEmpty()) Text("Position: ${details.altAzText}", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(4.dp))
                Text(details.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("OK") }
        }
    )
}

@Composable
private fun TimeField(value: String, onValue: (String) -> Unit, label: String, modifier: Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = { onValue(it.filter { ch -> ch.isDigit() }.take(4)) },
        label = { Text(label) },
        modifier = modifier,
    )
}

@Composable
private fun GuidePage(modifier: Modifier) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StarCatalog.guides.forEach { guide ->
            Text(guide.title, style = MaterialTheme.typography.titleMedium)
            Text(guide.body, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SkyCanvas(
    live: Boolean,
    latitude: Double,
    longitude: Double,
    utcMillis: Long,
    axes: () -> SkyAxes?,
    filters: Map<SkyCategory, Boolean>,
    onSelectObject: (Any) -> Unit,
    modifier: Modifier,
) {
    val amber = colorResource(R.color.amber_accent)
    val green = colorResource(R.color.field_green)
    val planetColor = Color(0xFFFF9933)
    val moonColor = Color(0xFFFFFFCC)
    val satColor = Color(0xFF66CCFF)
    val faint = amber.copy(alpha = 0.5f)
    val measurer = rememberTextMeasurer()
    val label = TextStyle(color = amber, fontSize = 11.sp)
    val polarisStyle = TextStyle(color = green, fontSize = 12.sp)

    val jd = SkyMath.julianDate(utcMillis)
    val lst = SkyMath.localSiderealDegrees(utcMillis, longitude)

    val tapTargets = remember { mutableStateOf(listOf<Pair<Offset, Any>>()) }

    Box(
        modifier
            .pointerInput(Unit) {
                detectTapGestures { tapOffset ->
                    val hit = tapTargets.value.minByOrNull { (pos, _) ->
                        (pos - tapOffset).getDistance()
                    }
                    if (hit != null && (hit.first - tapOffset).getDistance() <= 54f) {
                        onSelectObject(hit.second)
                    }
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val scale = min(size.width, size.height) / 2f * 0.86f
            val frame = if (live) axes() else null

            if (live && frame == null) {
                drawText(
                    measurer,
                    "Hold the phone up toward the sky. The top of the phone is up.",
                    topLeft = Offset(24f, cy),
                    style = label,
                )
                return@Canvas
            }

            val newTapTargets = mutableListOf<Pair<Offset, Any>>()

            if (!live) {
                drawCircle(faint, scale, Offset(cx, cy), style = Stroke(2.5f))
                drawText(measurer, "N", topLeft = Offset(cx - 8f, cy - scale - 4f), style = polarisStyle)
                drawText(measurer, "E", topLeft = Offset(cx + scale - 8f, cy - 8f), style = label)
                drawText(measurer, "S", topLeft = Offset(cx - 8f, cy + scale - 18f), style = label)
                drawText(measurer, "W", topLeft = Offset(cx - scale + 4f, cy - 8f), style = label)
            }

            val showStars = filters[SkyCategory.STARS] == true
            val showNav = filters[SkyCategory.NAVIGATION] == true
            val showPlanets = filters[SkyCategory.PLANETS] == true
            val showMoon = filters[SkyCategory.MOON] == true
            val showMeteors = filters[SkyCategory.METEOR_SHOWERS] == true
            val showSats = filters[SkyCategory.SATELLITES] == true
            val showLines = filters[SkyCategory.REFERENCE_LINES] == true

            val placed = HashMap<String, Offset>(StarCatalog.stars.size)

            if (showLines) {
                drawCircle(faint, scale, Offset(cx, cy), style = Stroke(1.5f))
                drawLine(faint, Offset(cx - scale, cy), Offset(cx + scale, cy), strokeWidth = 1f)
                drawLine(faint, Offset(cx, cy - scale), Offset(cx, cy + scale), strokeWidth = 1f)
            }

            StarCatalog.stars.forEach { star ->
                val isNav = star.id == "polaris" || star.constellation in listOf("Ursa Major", "Ursa Minor", "Cassiopeia", "Orion", "Crux")
                if (isNav && !showNav) return@forEach
                if (!isNav && !showStars) return@forEach

                val altAz = SkyMath.altAz(star.raHours, star.decDeg, latitude, lst)
                val offset = if (live) {
                    val projected = SkyMath.project(SkyMath.unitVector(altAz), frame!!, 70.0) ?: return@forEach
                    Offset(cx + projected.x * scale, cy - projected.y * scale)
                } else {
                    val chart = SkyMath.chartPoint(altAz.altitudeDeg, altAz.azimuthDeg) ?: return@forEach
                    Offset(cx + chart.first * scale, cy - chart.second * scale)
                }
                placed[star.id] = offset
                newTapTargets.add(offset to star)
            }

            if (showNav || showStars) {
                StarCatalog.lines.forEach { line ->
                    val a = placed[line.a] ?: return@forEach
                    val b = placed[line.b] ?: return@forEach
                    drawLine(faint, a, b, strokeWidth = 2f)
                }
            }

            placed.forEach { (id, offset) ->
                val star = StarCatalog.byId[id] ?: return@forEach
                val radius = ((5.2f - star.mag.toFloat()) * 1.6f).coerceIn(2f, 8f)
                drawCircle(if (id == "polaris") green else amber, radius, offset)
                if (star.labeled && star.name.isNotEmpty()) {
                    drawText(
                        measurer,
                        star.name,
                        topLeft = Offset(offset.x + 8f, offset.y - 8f),
                        style = if (id == "polaris") polarisStyle else label,
                    )
                }
            }

            if (showPlanets) {
                val planets = SkyEphemeris.getPlanets(jd)
                planets.forEach { planet ->
                    val altAz = SkyMath.altAz(planet.raHours, planet.decDeg, latitude, lst)
                    val offset = if (live) {
                        val projected = SkyMath.project(SkyMath.unitVector(altAz), frame!!, 70.0) ?: return@forEach
                        Offset(cx + projected.x * scale, cy - projected.y * scale)
                    } else {
                        val chart = SkyMath.chartPoint(altAz.altitudeDeg, altAz.azimuthDeg) ?: return@forEach
                        Offset(cx + chart.first * scale, cy - chart.second * scale)
                    }
                    drawCircle(planetColor, 6f, offset)
                    drawCircle(planetColor, 10f, offset, style = Stroke(1.5f))
                    drawText(measurer, planet.name, topLeft = Offset(offset.x + 10f, offset.y - 6f), style = label.copy(color = planetColor))
                    newTapTargets.add(offset to planet)
                }
            }

            if (showMoon) {
                val moon = SkyEphemeris.getMoon(utcMillis, jd)
                val altAz = SkyMath.altAz(moon.raHours, moon.decDeg, latitude, lst)
                val offset = if (live) {
                    val projected = SkyMath.project(SkyMath.unitVector(altAz), frame!!, 70.0)
                    projected?.let { Offset(cx + it.x * scale, cy - it.y * scale) }
                } else {
                    val chart = SkyMath.chartPoint(altAz.altitudeDeg, altAz.azimuthDeg)
                    chart?.let { Offset(cx + it.first * scale, cy - it.second * scale) }
                }
                if (offset != null) {
                    drawCircle(moonColor, 9f, offset)
                    drawText(measurer, "Moon", topLeft = Offset(offset.x + 12f, offset.y - 6f), style = label.copy(color = moonColor))
                    newTapTargets.add(offset to moon)
                }
            }

            if (showMeteors) {
                SkyEphemeris.meteorShowers.forEach { shower ->
                    val altAz = SkyMath.altAz(shower.radiantRaHours, shower.radiantDecDeg, latitude, lst)
                    val offset = if (live) {
                        val projected = SkyMath.project(SkyMath.unitVector(altAz), frame!!, 70.0) ?: return@forEach
                        Offset(cx + projected.x * scale, cy - projected.y * scale)
                    } else {
                        val chart = SkyMath.chartPoint(altAz.altitudeDeg, altAz.azimuthDeg) ?: return@forEach
                        Offset(cx + chart.first * scale, cy - chart.second * scale)
                    }
                    drawCircle(Color.Red, 5f, offset, style = Stroke(2f))
                    drawText(measurer, "${shower.name} Radiant", topLeft = Offset(offset.x + 8f, offset.y - 6f), style = label.copy(color = Color.Red))
                    newTapTargets.add(offset to shower)
                }
            }

            if (showSats) {
                val sats = SkyEphemeris.getSatellites(utcMillis)
                sats.forEach { sat ->
                    val altAz = SkyMath.altAz(sat.raHours, sat.decDeg, latitude, lst)
                    val offset = if (live) {
                        val projected = SkyMath.project(SkyMath.unitVector(altAz), frame!!, 70.0) ?: return@forEach
                        Offset(cx + projected.x * scale, cy - projected.y * scale)
                    } else {
                        val chart = SkyMath.chartPoint(altAz.altitudeDeg, altAz.azimuthDeg) ?: return@forEach
                        Offset(cx + chart.first * scale, cy - chart.second * scale)
                    }
                    drawRect(satColor, Offset(offset.x - 5f, offset.y - 5f), androidx.compose.ui.geometry.Size(10f, 10f), style = Stroke(2f))
                    drawText(measurer, sat.name, topLeft = Offset(offset.x + 10f, offset.y - 6f), style = label.copy(color = satColor))
                    newTapTargets.add(offset to sat)
                }
            }

            tapTargets.value = newTapTargets
        }
    }
}

private fun readLocation(
    context: android.content.Context,
    onResult: (com.example.arkmobile.fieldtools.GeoFix?, String) -> Unit,
) {
    val locator = LocationFix(context)
    if (!locator.servicesOn()) {
        onResult(null, "Location is turned off. Enter latitude and longitude.")
        return
    }
    val known = locator.lastKnown()
    locator.request { fresh ->
        val fix = fresh ?: known
        val note = when {
            fresh != null -> "Location filled in from this phone."
            known != null -> "Using the last location stored on this phone."
            else -> "No location fix. Enter latitude and longitude."
        }
        onResult(fix, note)
    }
}

private fun overrideMillis(year: String, month: String, day: String, hour: String, minute: String): Long? {
    val y = year.toIntOrNull() ?: return null
    val mo = month.toIntOrNull() ?: return null
    val d = day.toIntOrNull() ?: return null
    val h = hour.toIntOrNull() ?: return null
    val mi = minute.toIntOrNull() ?: return null
    return runCatching {
        java.time.ZonedDateTime.of(y, mo, d, h, mi, 0, 0, java.time.ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
    }.getOrNull()
}
