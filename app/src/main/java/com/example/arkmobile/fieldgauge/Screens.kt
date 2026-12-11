package com.example.arkmobile.fieldgauge

import android.content.Context
import android.content.Intent
import android.os.VibrationEffect
import androidx.core.content.edit
import androidx.core.net.toUri
import android.os.Vibrator
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import kotlin.math.*

// ---------- Digital level ----------
enum class LevelMode { FLAT, VERTICAL, SIDE }

/** Flat = screen up/down; Vertical = standing on the bottom edge; Side = resting on a long side edge. */
fun levelMode(t: Tilt): LevelMode = when {
    t.total <= 45f -> LevelMode.FLAT
    abs(t.gx) > abs(t.gy) -> LevelMode.SIDE
    else -> LevelMode.VERTICAL
}

/** Deviation from perfectly on-edge in Side mode (0° when the long edge is truly vertical). */
fun sideDeviation(t: Tilt): Float = if (t.gx >= 0f) t.plumb + 90f else t.plumb - 90f

/** Text rotation for Side mode so it reads upright with the phone held on its side. */
fun sideTextRotation(t: Tilt): Float = if (t.gx >= 0f) 90f else -90f

@Composable
private fun SideModeText(
    text: String, rotation: Float, boxHeight: Dp,
    style: TextStyle, fontWeight: FontWeight? = null,
) {
    Box(Modifier.width(48.dp).height(boxHeight), contentAlignment = Alignment.Center) {
        Text(text, Modifier.rotate(rotation), style = style, fontWeight = fontWeight, maxLines = 1)
    }
}

@Composable
fun LevelScreen(s: TiltSensor, log: LogStore, onBack: () -> Unit) {
    val t by s.tilt.collectAsState()
    val mode = levelMode(t)
    val sideDev = sideDeviation(t)
    ToolScaffold("Digital level",
        "Lay the phone flat for the round bubble. Stand it upright on its bottom edge for vertical, or rest it on either long side edge for horizontal. Green = within 0.1°. Calibrate first for best accuracy.",
        log, onBack, {
            when (mode) {
                LevelMode.VERTICAL -> "Vertical ${f(t.plumb)}"
                LevelMode.SIDE -> "Horizontal ${f(sideDev)}"
                LevelMode.FLAT -> "Pitch ${f(t.pitch)}, Roll ${f(t.roll)}"
            }
        }) {
        when (mode) {
            LevelMode.VERTICAL -> {
                Text("Vertical")
                Vial(t.plumb, 5f, abs(t.plumb) < 0.1f)
                Big(f(t.plumb))
            }
            LevelMode.SIDE -> {
                // Layout is transposed for a sideways phone: in the held (flipped) view the
                // text block ends up above the vial. Left edge down reads bottom-to-top in
                // portrait coordinates, so the row order flips with the down edge.
                val rotation = sideTextRotation(t)
                val leftDown = t.gx >= 0f
                val vialHeight = with(LocalDensity.current) {
                    LocalWindowInfo.current.containerSize.height.toDp() * 0.7f
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (!leftDown) {
                        SideModeText("Horizontal", rotation, 110.dp, MaterialTheme.typography.bodyLarge)
                        SideModeText(
                            f(sideDev), rotation, 160.dp,
                            MaterialTheme.typography.displaySmall, FontWeight.Bold,
                        )
                        SideModeText(
                            "Right edge down", rotation, 140.dp, MaterialTheme.typography.bodyLarge,
                        )
                        SideModeText(
                            "Lean: ${f(t.lean, 2)}", rotation, 125.dp, MaterialTheme.typography.bodyLarge,
                        )
                    }
                    VerticalVial(sideDev, 5f, abs(sideDev) < 0.1f, vialHeight)
                    if (leftDown) {
                        SideModeText(
                            "Lean: ${f(t.lean, 2)}", rotation, 125.dp, MaterialTheme.typography.bodyLarge,
                        )
                        SideModeText(
                            "Left edge down", rotation, 140.dp, MaterialTheme.typography.bodyLarge,
                        )
                        SideModeText(
                            f(sideDev), rotation, 160.dp,
                            MaterialTheme.typography.displaySmall, FontWeight.Bold,
                        )
                        SideModeText("Horizontal", rotation, 110.dp, MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            LevelMode.FLAT -> {
                Text("Flat")
                Bullseye(t.roll, t.pitch, 10f, abs(t.pitch) < 0.1f && abs(t.roll) < 0.1f)
                Big("${f(t.pitch)}  ${f(t.roll)}")
                Text("Pitch (front/back)   Roll (side/side)")
            }
        }
    }
}

// ---------- Inclinometer + slope calculator ----------
@Composable
fun InclineScreen(s: TiltSensor, log: LogStore, onBack: () -> Unit) {
    val t by s.tilt.collectAsState()
    var axis by rememberSaveable { mutableIntStateOf(0) }
    val live = when (axis) { 0 -> t.pitch; 1 -> t.roll; else -> t.plumb }
    var inMode by rememberSaveable { mutableIntStateOf(0) }
    var a by rememberSaveable { mutableStateOf("") }
    var b by rememberSaveable { mutableStateOf("") }
    val manualDeg: Float? = when (inMode) {
        0 -> a.toFloatOrNull()
        1 -> a.toFloatOrNull()?.let { atan(it / 100) / RAD }
        else -> {
            val rise = a.toFloatOrNull(); val run = b.toFloatOrNull()
            if (rise != null && run != null && run != 0f) atan(rise / run) / RAD else null
        }
    }
    ToolScaffold("Inclinometer & slope",
        "Place the phone on the surface. Pitch = along the phone's length, Roll = across it, Vertical = phone standing upright. The calculator below converts between degrees, percent grade and rise/run.",
        log, onBack, { slopeText(live) }) {
        Chips(listOf("Pitch", "Roll", "Vertical"), axis) { axis = it }
        Big(f(live, 2))
        Text(slopeText(live))
        HorizontalDivider()
        Text("Slope calculator", fontWeight = FontWeight.Bold)
        Chips(listOf("Degrees", "Percent", "Rise/Run"), inMode) { inMode = it; a = ""; b = "" }
        NumField(a, { a = it }, when (inMode) { 0 -> "Degrees"; 1 -> "Percent grade"; else -> "Rise" })
        if (inMode == 2) NumField(b, { b = it }, "Run (same units)")
        manualDeg?.let { Text(slopeText(it)) }
    }
}

// ---------- Angle finder / relative angle / alignment ----------
@Composable
fun CompareScreen(kind: Tool, s: TiltSensor, log: LogStore, onBack: () -> Unit) {
    val t by s.tilt.collectAsState()
    var ref by remember { mutableStateOf<Tilt?>(null) }
    val help = when (kind) {
        Tool.ANGLE -> "Place the phone on the first surface and tap Set A. Move it to the second surface, keeping the phone pointing the same way. The change is the angle between the surfaces. For an inside corner, the included angle is 180° minus the change."
        Tool.ALIGN -> "Place the phone on object A and tap Set A. Place it on object B the same way round. Changes near 0° mean the two are aligned."
        else -> "Tap Set zero at the starting position. Readings then show the change from that position."
    }
    val r = ref
    val dp = r?.let { t.pitch - it.pitch } ?: 0f
    val dr = r?.let { t.roll - it.roll } ?: 0f
    val dv = r?.let { t.plumb - it.plumb } ?: 0f
    val tot = r?.let { angleBetween(it, t) } ?: 0f
    ToolScaffold(kind.title, help, log, onBack,
        { if (r == null) "No reference set" else "Δpitch ${f(dp)}, Δroll ${f(dr)}, Δvertical ${f(dv)}, total ${f(tot)}" }) {
        CaptureButton(if (kind == Tool.RELATIVE) "Set zero" else "Set A (reference)", s, FLAT_AXES) { ref = it }
        if (r == null) { Text("Set a reference to begin"); return@ToolScaffold }
        Big(f(tot, 2), if (kind == Tool.ALIGN && tot < 0.5f) GREEN else Color.Unspecified)
        Text("Total angle change")
        Text("Δ Pitch ${f(dp, 2)}   Δ Roll ${f(dr, 2)}   Δ Vertical ${f(dv, 2)}")
        when (kind) {
            Tool.ANGLE -> Text("Included angle (inside corner): ${f(180f - tot, 2)}")
            Tool.ALIGN -> Text(if (tot < 0.5f) "ALIGNED (within 0.5°)" else "NOT aligned",
                color = if (tot < 0.5f) GREEN else RED, fontWeight = FontWeight.Bold)
            else -> {}
        }
        OutlinedButton(onClick = { ref = null }) { Text("Clear") }
    }
}

// ---------- Pitch & roll / vehicle tilt ----------
@Composable
fun VehicleScreen(s: TiltSensor, log: LogStore, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("fieldgauge_vehicle", Context.MODE_PRIVATE) }
    var zp by remember { mutableFloatStateOf(prefs.getFloat("p", 0f)) }
    var zr by remember { mutableFloatStateOf(prefs.getFloat("r", 0f)) }
    var warn by remember { mutableFloatStateOf(prefs.getFloat("w", 10f)) }
    var mount by remember { mutableIntStateOf(prefs.getInt("m", 0)) }
    fun save() = prefs.edit { putFloat("p", zp); putFloat("r", zr); putFloat("w", warn); putInt("m", mount) }
    val t by s.tilt.collectAsState()
    val rawP = if (mount == 0) t.pitch else t.lean
    val rawR = if (mount == 0) t.roll else -t.plumb
    val p = rawP - zp; val r = rawR - zr
    ToolScaffold("Pitch & roll / vehicle",
        "Use only while parked. Flat: lay the phone flat, top toward the front of the vehicle. Upright: phone in a dash mount facing you. Park on known-level ground and tap Zero here to cancel mount angle. Values turn red above the warning angle.",
        log, onBack, { "Pitch ${f(p)}, Roll ${f(r)}" }) {
        Chips(listOf("Flat", "Upright mount"), mount) { mount = it; save() }
        Bullseye(r, p, 20f, abs(p) < 0.5f && abs(r) < 0.5f)
        Text("Pitch (nose up +)")
        Big(f(p), if (abs(p) > warn) RED else Color.Unspecified)
        Text("Roll (right side up +)")
        Big(f(r), if (abs(r) > warn) RED else Color.Unspecified)
        Text("Warn above ${warn.roundToInt()}°")
        Slider(warn, { warn = it; save() }, valueRange = 1f..30f)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { zp = rawP; zr = rawR; save() }) { Text("Zero here") }
            OutlinedButton(onClick = { zp = 0f; zr = 0f; save() }) { Text("Clear zero") }
        }
    }
}

// ---------- Plumb line ----------
@Composable
fun PlumbScreen(s: TiltSensor, log: LogStore, onBack: () -> Unit) {
    val t by s.tilt.collectAsState()
    val ok = abs(t.plumb) < 0.1f && abs(t.lean) < 0.1f
    ToolScaffold("Plumb line",
        "Hold the phone's long edge against a door frame or wall to check side-to-side plumb. For a post or pole, press the back of the phone flat against it to read both side-to-side and lean.",
        log, onBack, { "Side ${f(t.plumb)}, Lean ${f(t.lean)}" }) {
        Vial(t.plumb, 5f, abs(t.plumb) < 0.1f)
        Big(f(t.plumb, 2), if (ok) GREEN else Color.Unspecified)
        Text("Side-to-side (top leans right +)")
        Text("Lean: ${f(t.lean, 2)}")
        if (ok) Text("PLUMB ✓", color = GREEN, fontWeight = FontWeight.Bold)
    }
}

// ---------- Surface flatness ----------
@Composable
fun FlatnessScreen(s: TiltSensor, log: LogStore, onBack: () -> Unit) {
    // Points kept in an encoded saveable string so they survive rotation.
    var ptsEncoded by rememberSaveable { mutableStateOf("") }
    val pts = remember(ptsEncoded) {
        mutableStateListOf<Tilt>().apply {
            if (ptsEncoded.isNotEmpty()) ptsEncoded.split(";").forEach { entry ->
                val parts = entry.split(",")
                val p = parts.getOrNull(0)?.toFloatOrNull()
                val r = parts.getOrNull(1)?.toFloatOrNull()
                if (p != null && r != null) add(Tilt(pitch = p, roll = r))
            }
        }
    }
    fun addPoint(t: Tilt) {
        pts.add(t)
        ptsEncoded = pts.joinToString(";") { "${it.pitch},${it.roll}" }
    }
    fun clearPoints() {
        pts.clear()
        ptsEncoded = ""
    }
    val tols = listOf(0.1f, 0.25f, 0.5f, 1f)
    var ti by rememberSaveable { mutableIntStateOf(1) }
    val tol = tols[ti]
    val enough = pts.size >= 2
    val sp = if (enough) pts.maxOf { it.pitch } - pts.minOf { it.pitch } else 0f
    val sr = if (enough) pts.maxOf { it.roll } - pts.minOf { it.roll } else 0f
    val mp = if (enough) pts.map { it.pitch }.average().toFloat() else 0f
    val mr = if (enough) pts.map { it.roll }.average().toFloat() else 0f
    val flat = sp <= tol && sr <= tol
    ToolScaffold("Surface flatness",
        "Keep the phone pointing the same way. Place it at a point, tap Add point, move to the next spot and repeat (corners + middle works well). Points in red differ most from the average.",
        log, onBack, { "${pts.size} points, spread pitch ${f(sp, 2)}, roll ${f(sr, 2)}, ${if (flat) "flat" else "uneven"} at ${tol}°" }) {
        Text("Tolerance")
        Chips(tols.map { "$it°" }, ti) { ti = it }
        CaptureButton("Add point ${pts.size + 1}", s, FLAT_AXES) { addPoint(it) }
        pts.forEachIndexed { i, p ->
            val bad = enough && (abs(p.pitch - mp) > tol / 2 || abs(p.roll - mr) > tol / 2)
            Text("Point ${i + 1}: pitch ${f(p.pitch, 2)}, roll ${f(p.roll, 2)}", color = if (bad) RED else Color.Unspecified)
        }
        if (enough) {
            Big(if (flat) "FLAT" else "UNEVEN", if (flat) GREEN else RED)
            Text("Spread: pitch ${f(sp, 2)}, roll ${f(sr, 2)}")
        }
        if (pts.isNotEmpty()) OutlinedButton(onClick = { clearPoints() }) { Text("Clear points") }
    }
}

// ---------- Height & distance ----------
@Composable
fun HeightScreen(s: TiltSensor, log: LogStore, onBack: () -> Unit) {
    val t by s.tilt.collectAsState()
    var mode by rememberSaveable { mutableIntStateOf(0) }
    var known by rememberSaveable { mutableStateOf("") }
    var top by rememberSaveable { mutableStateOf<Float?>(null) }
    var base by rememberSaveable { mutableStateOf<Float?>(null) }
    val tp = top; val bs = base; val kn = known.toFloatOrNull()
    val k = if (tp != null && bs != null) tan(tp * RAD) - tan(bs * RAD) else null
    val result = (if (k != null && kn != null && abs(k) > 1e-4f) (if (mode == 0) kn * k else kn / k) else null)
        ?.takeIf { it >= 0f }
    val what = if (mode == 0) "Height" else "Distance"
    ToolScaffold("Height & distance",
        "Find height: stand a measured horizontal distance from the object. Find distance: you must know the object's height. Hold the phone flat at eye level, screen up, and tilt it until you're sighting straight along the TOP edge at the target. Capture the top, then the base. Units match what you enter (m or ft).",
        log, onBack, { "$what ${result?.let { "%.2f".format(it) } ?: "-"} (top ${tp?.let { f(it) }}, base ${bs?.let { f(it) }}, known $known)" }) {
        Chips(listOf("Find height", "Find distance"), mode) { mode = it }
        NumField(known, { known = it }, if (mode == 0) "Horizontal distance to object" else "Known height of object")
        Text("Live elevation angle")
        Big(f(t.pitch))
        CaptureButton("Aim at TOP", s, PITCH_AXIS, 1000) { top = it.pitch }
        CaptureButton("Aim at BASE", s, PITCH_AXIS, 1000) { base = it.pitch }
        Text("Top: ${tp?.let { f(it, 2) } ?: "-"}    Base: ${bs?.let { f(it, 2) } ?: "-"}")
        result?.let { Big("$what: %.2f".format(it)) }
    }
}

// ---------- Tripod / antenna mast ----------
@Composable
fun TripodScreen(s: TiltSensor, log: LogStore, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val t by s.tilt.collectAsState()
    val tols = listOf(0.1f, 0.25f, 0.5f, 1f)
    var ti by rememberSaveable { mutableIntStateOf(2) }
    val tol = tols[ti]
    val mast = t.total > 45f
    val x = if (mast) t.plumb else t.roll
    val y = if (mast) t.lean else t.pitch
    val ok = abs(x) < tol && abs(y) < tol
    LaunchedEffect(ok) {
        if (ok) ctx.getSystemService(Vibrator::class.java)
            ?.vibrate(VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE))
    }
    ToolScaffold("Tripod / mast leveling",
        "Tripod: lay the phone on the head or mounting plate. Antenna mast: strap or hold the back of the phone flat against the mast (switches to mast mode automatically). Adjust legs or guy lines until the dot is centred — the phone buzzes when within tolerance.",
        log, onBack, { "${if (mast) "Mast" else "Tripod"}: ${f(x, 2)} / ${f(y, 2)}" }) {
        Text(if (mast) "Mast (vertical) mode" else "Tripod (flat) mode")
        Chips(tols.map { "±$it°" }, ti) { ti = it }
        Bullseye(x, y, 5f, ok)
        Big(if (ok) "LEVEL ✓" else "${f(x)}  ${f(y)}", if (ok) GREEN else Color.Unspecified)
    }
}

// ---------- Measurement log ----------
@Composable
fun LogScreen(log: LogStore, onBack: () -> Unit) {
    val ctx = LocalContext.current
    ToolScaffold("Measurement log",
        "Readings saved from any tool appear here. Export sends a CSV you can save or email.",
        null, onBack) {
        Button(onClick = {
            ctx.startActivity(Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_TEXT, log.csv()), "Export log"))
        }) { Text("Export CSV") }
        if (log.entries.isEmpty()) Text("No readings saved yet")
        log.entries.forEach { e ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(e.label, fontWeight = FontWeight.Bold)
                    Text("${e.mode} • ${DateFormat.getDateTimeInstance().format(Date(e.time))}")
                    Text(e.values)
                    if (e.notes.isNotBlank()) Text("Notes: ${e.notes}")
                    Row {
                        e.photo?.let { p ->
                            TextButton(onClick = {
                                runCatching {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, p.toUri())
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                                }
                            }) { Text("View photo") }
                        }
                        TextButton(onClick = { log.remove(e) }) { Text("Delete", color = RED) }
                    }
                }
            }
        }
    }
}

// ---------- Calibration ----------
@Composable
fun CalibrateScreen(s: TiltSensor, onBack: () -> Unit) {
    var mode by remember { mutableIntStateOf(0) }
    var first by remember { mutableStateOf<Tilt?>(null) }
    var msg by remember { mutableStateOf("") }
    val o = s.off
    val steps = if (mode == 0)
        "1. Remove a bulky case. Lay the phone flat on a stable surface (it doesn't need to be perfectly level). Mark its corners with tape.\n2. Tap Step 1 and hold still for 3 seconds.\n3. Rotate the phone 180° flat in the same spot (top end where the bottom was).\n4. Tap Step 2 and hold still."
    else
        "1. Stand the phone upright on its bottom edge with its back against a door frame or wall.\n2. Tap Step 1 and hold still for 3 seconds.\n3. Turn the phone around so the screen faces the wall — same bottom edge down, same spot.\n4. Tap Step 2 and hold still."
    ToolScaffold("Calibrate",
        "Two-position calibration cancels the phone's built-in sensor error, even on a surface that isn't perfectly level. Recalibrate after changing cases or if readings seem off.",
        null, onBack) {
        Chips(listOf("Flat (level)", "Vertical (plumb)"), mode) { mode = it; first = null; msg = "" }
        Text(steps)
        CaptureButton(if (first == null) "Step 1: Capture" else "Step 2: Capture after rotating", s,
            if (mode == 0) FLAT_AXES else PLUMB_AXIS, ms = 3000, calibrated = false) { r ->
            val a = first
            if (a == null) { first = r; msg = "Step 1 done. Now rotate the phone 180° and tap Step 2." }
            else {
                if (mode == 0) {
                    s.setOffsets(o.copy(p = (a.pitch + r.pitch) / 2, r = (a.roll + r.roll) / 2))
                    msg = "Calibrated ✓  (surface tilt was ${f((a.pitch - r.pitch) / 2, 2)} / ${f((a.roll - r.roll) / 2, 2)})"
                } else {
                    s.setOffsets(o.copy(v = (a.plumb + r.plumb) / 2))
                    msg = "Calibrated ✓  (wall was ${f((a.plumb - r.plumb) / 2, 2)} off plumb)"
                }
                first = null
            }
        }
        if (msg.isNotEmpty()) Text(msg, fontWeight = FontWeight.Bold)
        Text("Offsets — pitch ${f(s.off.p, 2)}, roll ${f(s.off.r, 2)}, vertical ${f(s.off.v, 2)}")
        OutlinedButton(onClick = { s.setOffsets(Offsets(0f, 0f, 0f)); first = null; msg = "Calibration reset" }) {
            Text("Reset calibration")
        }
    }
}
