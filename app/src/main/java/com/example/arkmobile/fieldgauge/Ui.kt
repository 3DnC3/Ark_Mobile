package com.example.arkmobile.fieldgauge

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

val GREEN = Color(0xFF4CAF50)
val RED = Color(0xFFC62828)
val AMBER = Color(0xFFF9A825)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolScaffold(
    title: String, help: String, log: LogStore?, onBack: () -> Unit,
    values: () -> String = { "" }, content: @Composable ColumnScope.() -> Unit
) {
    var showHelp by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf<String?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(title = { Text(title) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = { TextButton(onClick = { showHelp = true }) { Text("Help") } })
        },
        floatingActionButton = {
            if (log != null) ExtendedFloatingActionButton(onClick = { saving = values() }) { Text("Save reading") }
        }
    ) { p ->
        Column(
            Modifier.padding(p).padding(16.dp).fillMaxSize().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) { content(); Spacer(Modifier.height(80.dp)) }
    }
    if (showHelp) AlertDialog(
        onDismissRequest = { showHelp = false }, title = { Text(title) }, text = { Text(help) },
        confirmButton = { TextButton(onClick = { showHelp = false }) { Text("OK") } })
    saving?.let { v -> SaveDialog(title, v, log!!) { saving = null } }
}

@Composable
fun SaveDialog(mode: String, values: String, log: LogStore, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var label by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var photo by remember { mutableStateOf<Uri?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            photo = uri
        }
    }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Save reading") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(values)
                OutlinedTextField(label, { label = it }, label = { Text("Label") }, singleLine = true)
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") })
                TextButton(onClick = {
                    pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text(if (photo == null) "Add photo (optional)" else "Photo attached ✓") }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                log.add(LogEntry(System.currentTimeMillis(), label.ifBlank { mode }, mode, values, notes, photo?.toString()))
                onDone()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } })
}

@Composable
fun Big(text: String, color: Color = Color.Unspecified) =
    Text(text, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = color)

@Composable
fun Chips(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEachIndexed { i, s ->
            FilterChip(selected = i == selected, onClick = { onSelect(i) }, label = { Text(s) })
        }
    }
}

@Composable
fun NumField(v: String, on: (String) -> Unit, label: String) =
    OutlinedTextField(v, on, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))

/** Averages for [ms] then returns the reading; shows an error if the phone moved. */
@Composable
fun CaptureButton(
    label: String, s: TiltSensor, axes: (Tilt) -> List<Float>, ms: Long = 1500,
    calibrated: Boolean = true, onResult: (Tilt) -> Unit
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf(false) }
    Button(enabled = !busy, onClick = {
        busy = true; err = false
        scope.launch {
            val r = s.capture(calibrated, ms, axes)
            busy = false
            if (r == null) err = true else onResult(r)
        }
    }) { Text(if (busy) "Hold still…" else label) }
    if (err) Text("Phone moved — try again", color = RED)
}

/** Round bubble. x: right side up = +, y: top up = +. Bubble moves to the high side. */
@Composable
fun Bullseye(x: Float, y: Float, range: Float, ok: Boolean) {
    val line = MaterialTheme.colorScheme.outline
    Canvas(Modifier.size(240.dp)) {
        val r = size.minDimension / 2
        drawCircle(line, r, style = Stroke(4f))
        drawCircle(line, r / 4, style = Stroke(2f))
        drawLine(line, Offset(center.x - r, center.y), Offset(center.x + r, center.y))
        drawLine(line, Offset(center.x, center.y - r), Offset(center.x, center.y + r))
        val br = r / 8
        val bx = (x / range).coerceIn(-1f, 1f) * (r - br)
        val by = (-y / range).coerceIn(-1f, 1f) * (r - br)
        drawCircle(if (ok) GREEN else AMBER, br, Offset(center.x + bx, center.y + by))
    }
}

/** Vertical tube vial: the horizontal [Vial] turned 90°, bubble travels up/down. */
@Composable
fun VerticalVial(v: Float, range: Float, ok: Boolean, height: Dp = 240.dp) {
    val line = MaterialTheme.colorScheme.outline
    Canvas(Modifier.width(56.dp).height(height)) {
        val h = size.height; val w = size.width
        drawRoundRect(line, style = Stroke(4f), cornerRadius = CornerRadius(w / 2))
        drawLine(line, Offset(0f, h / 2 - w / 2), Offset(w, h / 2 - w / 2))
        drawLine(line, Offset(0f, h / 2 + w / 2), Offset(w, h / 2 + w / 2))
        val by = h / 2 + (v / range).coerceIn(-1f, 1f) * (h / 2 - w / 2)
        drawCircle(if (ok) GREEN else AMBER, w * 0.38f, Offset(w / 2, by))
    }
}

/** Tube vial for one axis. */
@Composable
fun Vial(v: Float, range: Float, ok: Boolean) {
    val line = MaterialTheme.colorScheme.outline
    Canvas(Modifier.fillMaxWidth().height(56.dp)) {
        val h = size.height; val w = size.width
        drawRoundRect(line, style = Stroke(4f), cornerRadius = CornerRadius(h / 2))
        drawLine(line, Offset(w / 2 - h / 2, 0f), Offset(w / 2 - h / 2, h))
        drawLine(line, Offset(w / 2 + h / 2, 0f), Offset(w / 2 + h / 2, h))
        val bx = w / 2 + (v / range).coerceIn(-1f, 1f) * (w / 2 - h / 2)
        drawCircle(if (ok) GREEN else AMBER, h * 0.38f, Offset(bx, h / 2))
    }
}
