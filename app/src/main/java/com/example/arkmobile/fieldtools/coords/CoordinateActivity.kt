package com.example.arkmobile.fieldtools.coords

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.arkmobile.fieldtools.FieldToolActivity
import com.example.arkmobile.fieldtools.FieldToolScaffold
import com.example.arkmobile.fieldtools.LocationFix

class CoordinateActivity : FieldToolActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setToolContent {
            FieldToolScaffold("Coordinates", onBack = { finish() }) { padding ->
                CoordinateScreen(Modifier.padding(padding))
            }
        }
    }
}

private enum class CoordMode(val label: String) { DD("Decimal"), DDM("Deg min"), DMS("Deg min sec") }

@Composable
private fun CoordinateScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val fixes = remember { LocationFix(context.applicationContext) }
    var mode by rememberSaveable { mutableIntStateOf(0) }
    var lat by rememberSaveable { mutableStateOf("") }
    var lon by rememberSaveable { mutableStateOf("") }
    var latMin by rememberSaveable { mutableStateOf("") }
    var latSec by rememberSaveable { mutableStateOf("") }
    var lonMin by rememberSaveable { mutableStateOf("") }
    var lonSec by rememberSaveable { mutableStateOf("") }
    var latNorth by rememberSaveable { mutableStateOf(true) }
    var lonEast by rememberSaveable { mutableStateOf(false) }
    var note by rememberSaveable { mutableStateOf("") }
    var paste by rememberSaveable { mutableStateOf("") }

    val point = currentPoint(CoordMode.entries[mode], lat, lon, latMin, latSec, lonMin, lonSec, latNorth, lonEast)
    val error = pointError(CoordMode.entries[mode], lat, lon, latMin, latSec, lonMin, lonSec, latNorth, lonEast)

    fun show(value: LatLon, which: Int = mode) {
        val dmsLat = Coordinates.splitDms(value.latitude)
        val dmsLon = Coordinates.splitDms(value.longitude)
        val ddmLat = Coordinates.splitDdm(value.latitude)
        val ddmLon = Coordinates.splitDdm(value.longitude)
        latNorth = value.latitude >= 0
        lonEast = value.longitude >= 0
        when (CoordMode.entries[which]) {
            CoordMode.DD -> {
                lat = trimNum(value.latitude)
                lon = trimNum(value.longitude)
            }
            CoordMode.DDM -> {
                lat = ddmLat.degrees.toString()
                latMin = trimNum(ddmLat.minutes)
                lon = ddmLon.degrees.toString()
                lonMin = trimNum(ddmLon.minutes)
            }
            CoordMode.DMS -> {
                lat = dmsLat.degrees.toString()
                latMin = dmsLat.minutes.toString()
                latSec = trimNum(dmsLat.seconds)
                lon = dmsLon.degrees.toString()
                lonMin = dmsLon.minutes.toString()
                lonSec = trimNum(dmsLon.seconds)
            }
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            note = "Location permission is off. You can still type coordinates."
            return@rememberLauncherForActivityResult
        }
        if (!fixes.servicesOn()) {
            note = "Location is turned off on this phone."
            return@rememberLauncherForActivityResult
        }
        note = "Looking for a fix\u2026"
        fixes.request { fix ->
            if (fix == null) {
                note = "No location fix. You can still type coordinates."
            } else {
                show(LatLon(fix.latitude, fix.longitude))
                note = "Filled from this phone. Check it before you copy it."
            }
        }
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text(
            "Manual conversion does not need GPS. Location is used only if you ask for the phone's position, and it stays on the phone.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CoordMode.entries.forEachIndexed { index, item ->
                FilterChip(selected = mode == index, onClick = {
                    val current = point
                    mode = index
                    if (current != null) show(current, index)
                }, label = { Text(item.label) })
            }
        }
        when (CoordMode.entries[mode]) {
            CoordMode.DD -> {
                NumField("Latitude", lat) { lat = it }
                NumField("Longitude", lon) { lon = it }
                Text("South and west are negative. Example: 38.889484, -77.035278", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            CoordMode.DDM -> {
                AxisFields("Latitude", lat, { lat = it }, latMin, { latMin = it }, null, {}, latNorth, { latNorth = it }, north = true)
                AxisFields("Longitude", lon, { lon = it }, lonMin, { lonMin = it }, null, {}, lonEast, { lonEast = it }, north = false)
            }
            CoordMode.DMS -> {
                AxisFields("Latitude", lat, { lat = it }, latMin, { latMin = it }, latSec, { latSec = it }, latNorth, { latNorth = it }, north = true)
                AxisFields("Longitude", lon, { lon = it }, lonMin, { lonMin = it }, lonSec, { lonSec = it }, lonEast, { lonEast = it }, north = false)
            }
        }
        Row {
            TextButton(onClick = {
                val current = point
                if (current == null) {
                    note = error ?: "Enter both coordinates before swapping."
                } else {
                    val swapped = Coordinates.fromDecimal(current.longitude, current.latitude)
                    if (swapped == null) {
                        note = "Swapping would put latitude outside \u00b190\u00b0, so it was left as entered."
                    } else {
                        show(swapped)
                        note = "Latitude and longitude were swapped."
                    }
                }
            }) { Text("Swap lat / lon") }
            TextButton(onClick = {
                val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
                if (fine == PackageManager.PERMISSION_GRANTED) {
                    permission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                } else {
                    note = "ARK uses location only to fill these fields."
                    permission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                }
            }) { Text("Use current location") }
        }
        if (error != null && (lat.isNotBlank() || lon.isNotBlank())) {
            Text(error, color = MaterialTheme.colorScheme.error)
        }
        if (note.isNotBlank()) {
            Text(note, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
        }
        if (point != null) {
            Card(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FormatLine("Decimal degrees", Coordinates.formatDd(point))
                    FormatLine("Degrees, decimal minutes", Coordinates.formatDdm(point))
                    FormatLine("Degrees, minutes, seconds", Coordinates.formatDms(point))
                    Text("For ARK Maps", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                    Text(Coordinates.formatMaps(point), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(ClipData.newPlainText("coordinates", Coordinates.formatMaps(point)))
                        note = "Copied as latitude, longitude in decimal degrees."
                    }) { Text("Copy for ARK Maps") }
                }
            }
        }
        Text("Paste", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        OutlinedTextField(
            value = paste,
            onValueChange = { paste = it },
            label = { Text("Decimal, DDM, or DMS") },
            modifier = Modifier.fillMaxWidth(),
        )
        TextButton(onClick = {
            val parsed = Coordinates.parse(paste)
            if (parsed == null) note = "Could not read that coordinate."
            else {
                show(parsed)
                note = "Pasted coordinates."
            }
        }) { Text("Read pasted coordinates") }
    }
}

@Composable
private fun FormatLine(label: String, value: String) {
    Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
    Text(value)
}

@Composable
private fun AxisFields(
    title: String,
    deg: String,
    onDeg: (String) -> Unit,
    min: String,
    onMin: (String) -> Unit,
    sec: String?,
    onSec: (String) -> Unit,
    positive: Boolean,
    onPositive: (Boolean) -> Unit,
    north: Boolean,
) {
    Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumField("Degrees", deg, Modifier.weight(1f), onDeg)
        NumField("Minutes", min, Modifier.weight(1f), onMin)
        if (sec != null) NumField("Seconds", sec, Modifier.weight(1f), onSec)
    }
    Row {
        FilterChip(selected = positive, onClick = { onPositive(true) }, label = { Text(if (north) "N" else "E") })
        FilterChip(
            selected = !positive,
            onClick = { onPositive(false) },
            label = { Text(if (north) "S" else "W") },
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

@Composable
private fun NumField(label: String, value: String, modifier: Modifier = Modifier.fillMaxWidth(), onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { next ->
            if (next.length <= 16 && next.all { it.isDigit() || it == '.' || it == ',' || it == '-' }) onChange(next)
        },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier.padding(top = 4.dp),
    )
}

private fun currentPoint(
    mode: CoordMode,
    lat: String,
    lon: String,
    latMin: String,
    latSec: String,
    lonMin: String,
    lonSec: String,
    latNorth: Boolean,
    lonEast: Boolean,
): LatLon? = when (mode) {
    CoordMode.DD -> {
        val la = lat.toSigned() ?: return null
        val lo = lon.toSigned() ?: return null
        Coordinates.fromDecimal(la, lo)
    }
    CoordMode.DDM -> Coordinates.fromParts(
        lat.toUnsigned() ?: return null, latMin.toUnsigned() ?: return null, 0.0, latNorth,
        lon.toUnsigned() ?: return null, lonMin.toUnsigned() ?: return null, 0.0, lonEast,
    )
    CoordMode.DMS -> Coordinates.fromParts(
        lat.toUnsigned() ?: return null, latMin.toUnsigned() ?: return null, latSec.toUnsigned() ?: return null, latNorth,
        lon.toUnsigned() ?: return null, lonMin.toUnsigned() ?: return null, lonSec.toUnsigned() ?: return null, lonEast,
    )
}

private fun pointError(
    mode: CoordMode,
    lat: String,
    lon: String,
    latMin: String,
    latSec: String,
    lonMin: String,
    lonSec: String,
    latNorth: Boolean,
    lonEast: Boolean,
): String? {
    if (lat.isBlank() && lon.isBlank()) return null
    val point = currentPoint(mode, lat, lon, latMin, latSec, lonMin, lonSec, latNorth, lonEast)
    if (point != null) return null
    return when (mode) {
        CoordMode.DD -> Coordinates.validate(lat.toSigned() ?: Double.NaN, lon.toSigned() ?: Double.NaN)
            ?: "Enter a latitude and a longitude."
        else -> "Check degrees, minutes, and seconds. Minutes and seconds must be under 60."
    }
}

private fun String.toSigned(): Double? = replace(',', '.').toDoubleOrNull()
private fun String.toUnsigned(): Double? = toSigned()?.takeIf { it >= 0.0 }

private fun trimNum(value: Double): String {
    val text = String.format(java.util.Locale.US, "%.6f", kotlin.math.abs(value)).trimEnd('0').trimEnd('.')
    return if (value < 0) "-$text" else text
}
