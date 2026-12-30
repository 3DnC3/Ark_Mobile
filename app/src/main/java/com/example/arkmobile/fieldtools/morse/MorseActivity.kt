package com.example.arkmobile.fieldtools.morse

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.arkmobile.fieldtools.FieldToolActivity
import com.example.arkmobile.fieldtools.FieldToolScaffold
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MorseActivity : FieldToolActivity() {
    private var torchId: String? = null
    private var torchLit = false
    private val resumed = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cameras = getSystemService(CameraManager::class.java)
        torchId = cameras?.let { manager ->
            runCatching {
                manager.cameraIdList.firstOrNull { id ->
                    manager.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                }
            }.getOrNull()
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setToolContent {
            MorseScreen(
                resumed = resumed.value,
                torchAvailable = torchId != null,
                onBrightness = { level ->
                    val params = window.attributes
                    params.screenBrightness = level ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    window.attributes = params
                },
                onTorch = { on -> setTorch(on) },
                onBack = { finish() },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        resumed.value = true
    }

    override fun onPause() {
        resumed.value = false
        setTorch(false)
        val params = window.attributes
        params.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = params
        super.onPause()
    }

    private fun setTorch(on: Boolean) {
        val id = torchId ?: return
        val manager = getSystemService(CameraManager::class.java) ?: return
        if (torchLit == on) return
        val ok = runCatching { manager.setTorchMode(id, on) }.isSuccess
        torchLit = on && ok
    }
}

private enum class MorsePage(val label: String) { Transmit("Transmit"), Receive("Receive"), Manual("Manual") }

@Composable
private fun MorseScreen(
    resumed: Boolean,
    torchAvailable: Boolean,
    onBrightness: (Float?) -> Unit,
    onTorch: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    var page by remember { mutableIntStateOf(0) }
    FieldToolScaffold("Morse", onBack = onBack) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MorsePage.entries.forEachIndexed { index, item ->
                    FilterChip(selected = page == index, onClick = { page = index }, label = { Text(item.label) })
                }
            }
            when (MorsePage.entries[page]) {
                MorsePage.Transmit -> TransmitPage(resumed, torchAvailable, onBrightness, onTorch, Modifier.weight(1f))
                MorsePage.Receive -> ReceivePage(resumed, Modifier.weight(1f))
                MorsePage.Manual -> ManualPage(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TransmitPage(
    resumed: Boolean,
    torchAvailable: Boolean,
    onBrightness: (Float?) -> Unit,
    onTorch: (Boolean) -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
    var wpm by remember { mutableFloatStateOf(8f) }
    var brightness by remember { mutableFloatStateOf(1f) }
    var status by remember { mutableStateOf("Ready. Nothing has been sent.") }
    var screenFlash by remember { mutableStateOf(false) }
    var lightOn by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var useTorch by remember { mutableStateOf(false) }
    var pulses by remember { mutableStateOf<List<MorsePulse>>(emptyList()) }
    var index by remember { mutableIntStateOf(0) }

    fun hardwareOff() {
        lightOn = false
        onTorch(false)
        onBrightness(null)
    }

    fun stop(note: String) {
        job?.cancel()
        job = null
        screenFlash = false
        hardwareOff()
        index = 0
        status = note
    }

    fun play(from: Int, sequence: List<MorsePulse> = pulses) {
        job?.cancel()
        if (useTorch) onBrightness(null) else onBrightness(brightness)
        status = "Sending"
        val launched = scope.launch {
            for (i in from until sequence.size) {
                index = i
                val pulse = sequence[i]
                lightOn = pulse.on
                if (useTorch) onTorch(pulse.on) else screenFlash = true
                delay(pulse.durationMs)
            }
            hardwareOff()
            screenFlash = false
            index = 0
            if (job === coroutineContext[Job]) job = null
            status = "Finished flashing this message."
        }
        job = launched
    }

    LaunchedEffect(resumed) {
        if (!resumed && job != null) stop("Stopped because the screen closed.")
    }

    val pulseState = rememberUpdatedState(pulses)
    val indexState = rememberUpdatedState(index)
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val sequence = pulseState.value
        if (!granted) {
            status = "Camera permission is off, so the flashlight was not used."
            useTorch = false
        } else if (sequence.isNotEmpty()) {
            useTorch = true
            play(indexState.value, sequence)
        }
    }

    if (screenFlash && !useTorch) {
        Dialog(
            onDismissRequest = { stop("Stopped.") },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Column(Modifier.fillMaxSize()) {
                Box(
                    Modifier.weight(1f).fillMaxWidth().background(if (lightOn) Color.White else Color.Black),
                )
                Row(Modifier.fillMaxWidth().background(Color.Black).padding(8.dp)) {
                    TextButton(onClick = {
                        job?.cancel()
                        job = null
                        hardwareOff()
                        screenFlash = false
                        status = "Paused."
                    }) { Text("Pause") }
                    TextButton(onClick = { stop("Stopped.") }) { Text("Stop") }
                }
            }
        }
    }

    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text(
            "Screen flash uses the display. Flashlight uses the camera light and needs camera permission. Nothing is recorded or sent off the phone. SOS on screen and SOS on light send the distress prosign as one group. Typing SOS sends three separate letters.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = message,
            onValueChange = { message = it.take(240) },
            label = { Text("Message") },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        val encoded = MorseCode.encode(message)
        if (encoded.morse.isNotEmpty()) {
            Text(encoded.morse, modifier = Modifier.padding(top = 8.dp))
        }
        if (encoded.skipped.isNotEmpty()) {
            Text("Skipped: ${encoded.skipped}", color = MaterialTheme.colorScheme.error)
        }
        Text("Speed ${wpm.toInt()} WPM", modifier = Modifier.padding(top = 8.dp))
        Slider(value = wpm, onValueChange = { if (job == null) wpm = it }, valueRange = 5f..20f)
        Text("Screen brightness ${(brightness * 100).toInt()}%")
        Slider(value = brightness, onValueChange = { if (job == null) brightness = it }, valueRange = 0.35f..1f)
        Text(status, modifier = Modifier.padding(top = 8.dp))
        Row {
            TextButton(onClick = {
                val next = pulsesForPattern(MorseCode.DISTRESS, wpm.toInt())
                message = "SOS"
                pulses = next
                index = 0
                useTorch = false
                play(0)
            }, enabled = job == null) { Text("SOS on screen") }
            TextButton(onClick = {
                if (!torchAvailable) {
                    status = "This phone has no flashlight."
                    return@TextButton
                }
                pulses = pulsesForPattern(MorseCode.DISTRESS, wpm.toInt())
                message = "SOS"
                index = 0
                useTorch = true
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    cameraPermission.launch(Manifest.permission.CAMERA)
                } else play(0)
            }, enabled = job == null) { Text("SOS on light") }
        }
        Row {
            TextButton(onClick = {
                val next = pulsesForText(message, wpm.toInt())
                if (next.isEmpty()) {
                    status = "Enter letters or numbers to send."
                    return@TextButton
                }
                pulses = next
                index = 0
                useTorch = false
                play(0)
            }, enabled = job == null) { Text("Screen") }
            TextButton(onClick = {
                if (!torchAvailable) {
                    status = "This phone has no flashlight."
                    return@TextButton
                }
                val next = pulsesForText(message, wpm.toInt())
                if (next.isEmpty()) {
                    status = "Enter letters or numbers to send."
                    return@TextButton
                }
                pulses = next
                index = 0
                useTorch = true
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    cameraPermission.launch(Manifest.permission.CAMERA)
                } else play(0)
            }, enabled = job == null) { Text("Flashlight") }
            if (job != null) {
                TextButton(onClick = {
                    job?.cancel()
                    job = null
                    hardwareOff()
                    screenFlash = false
                    status = "Paused."
                }) { Text("Pause") }
            } else if (index in 1 until pulses.size) {
                TextButton(onClick = { play(index) }) { Text("Resume") }
            }
            TextButton(onClick = { stop("Stopped.") }, enabled = job != null || index != 0) { Text("Stop") }
        }
    }
}

@Composable
private fun ReceivePage(resumed: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val decoder = remember { MorseDecoder() }
    var listening by remember { mutableStateOf(false) }
    var wpm by remember { mutableFloatStateOf(8f) }
    var sensitivity by remember { mutableFloatStateOf(0.55f) }
    var text by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf("") }
    var weak by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf("Point the camera at the other light. Match its speed.") }
    decoder.unitMs = morseUnitMs(wpm.toInt())
    decoder.sensitivity = sensitivity

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            listening = true
            note = "Listening. A ~ mark was unclear. Brackets are not a known letter."
        } else {
            listening = false
            note = "Camera permission is needed to watch a light. Nothing is recorded."
        }
    }

    Column(modifier.fillMaxSize()) {
        if (listening && resumed) {
            ReceivePreview(
                onLuma = { luma ->
                    val heard = decoder.sample(luma, android.os.SystemClock.elapsedRealtime())
                    pending = decoder.pending
                    weak = decoder.signalWeak
                    heard.forEach { event ->
                        text += when (event) {
                            is MorseHeard.Glyph -> event.text
                            MorseHeard.WordSpace -> " "
                        }
                    }
                },
                onFailed = { note = it },
            )
        } else {
            Text(
                "Camera permission is used only while you listen, to measure brightness. No photo is saved and nothing is uploaded.",
                modifier = Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(Modifier.padding(16.dp)) {
            Text(if (listening) "Pending: ${pending.ifBlank { "\u2014" }}" else "Paused")
            if (listening && weak) Text("Signal is too weak or steady to read.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = text,
                onValueChange = { if (!listening) text = it },
                label = { Text("Decoded text") },
                readOnly = listening,
                modifier = Modifier.fillMaxWidth(),
            )
            Text("Expected speed ${wpm.toInt()} WPM")
            Slider(value = wpm, onValueChange = { wpm = it }, valueRange = 5f..20f)
            Text("Sensitivity")
            Slider(value = sensitivity, onValueChange = { sensitivity = it }, valueRange = 0.35f..0.8f)
            Row {
                TextButton(onClick = {
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                        PackageManager.PERMISSION_GRANTED
                    if (granted) {
                        listening = true
                        note = "Listening."
                    } else {
                        note = "Camera permission lets ARK watch the light. It does not save video."
                        permission.launch(Manifest.permission.CAMERA)
                    }
                }, enabled = !listening) { Text(if (text.isEmpty()) "Start" else "Resume") }
                TextButton(onClick = { listening = false; note = "Paused. You can correct the text." }, enabled = listening) { Text("Pause") }
                TextButton(onClick = {
                    listening = false
                    decoder.reset()
                    pending = ""
                    note = "Stopped."
                }) { Text("Stop") }
                TextButton(onClick = {
                    text = ""
                    decoder.reset()
                    pending = ""
                }) { Text("Clear") }
            }
            Row {
                TextButton(onClick = {
                    if (decoder.lastOnMs > 0) {
                        decoder.unitMs = decoder.lastOnMs.coerceIn(40, 1000)
                        wpm = (1200f / decoder.unitMs).coerceIn(5f, 20f)
                        note = "Dot length set from the last flash."
                    }
                }) { Text("Last flash was a dot") }
                TextButton(onClick = {
                    if (decoder.lastOnMs > 0) {
                        decoder.unitMs = (decoder.lastOnMs / 3).coerceIn(40, 1000)
                        wpm = (1200f / decoder.unitMs).coerceIn(5f, 20f)
                        note = "Dash length set from the last flash."
                    }
                }) { Text("Last flash was a dash") }
            }
        }
    }
}

@Composable
private fun ColumnScope.ReceivePreview(onLuma: (Float) -> Unit, onFailed: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val lumaState = rememberUpdatedState(onLuma)
    val failedState = rememberUpdatedState(onFailed)
    val view = remember { PreviewView(context) }
    DisposableEffect(lifecycle) {
        val future = ProcessCameraProvider.getInstance(context)
        val executor = Executors.newSingleThreadExecutor()
        val cancelled = AtomicBoolean(false)
        var analysis: ImageAnalysis? = null
        val listener = Runnable {
            if (cancelled.get()) return@Runnable
            val provider = runCatching { future.get() }.getOrNull() ?: return@Runnable
            val preview = androidx.camera.core.Preview.Builder().build().also {
                it.surfaceProvider = view.surfaceProvider
            }
            val frames = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                .build()
            analysis = frames
            frames.setAnalyzer(executor) { image ->
                val luma = centerLuma(image)
                image.close()
                view.post { lumaState.value(luma) }
            }
            val bound = runCatching {
                provider.unbindAll()
                provider.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, preview, frames)
            }
            if (bound.isFailure) {
                view.post { failedState.value("The camera did not start. You can still decode by hand.") }
            }
        }
        future.addListener(listener, ContextCompat.getMainExecutor(context))
        onDispose {
            cancelled.set(true)
            analysis?.clearAnalyzer()
            if (future.isDone) runCatching { future.get().unbindAll() }
            executor.shutdown()
        }
    }
    AndroidView(factory = { view }, modifier = Modifier.fillMaxWidth().weight(1f))
}

private fun centerLuma(image: ImageProxy): Float {
    val plane = image.planes.firstOrNull() ?: return 0f
    val buffer = plane.buffer
    val width = image.width
    val height = image.height
    val x0 = width * 3 / 8
    val x1 = width * 5 / 8
    val y0 = height * 3 / 8
    val y1 = height * 5 / 8
    var sum = 0L
    var count = 0
    var y = y0
    while (y < y1) {
        var x = x0
        while (x < x1) {
            val index = y * plane.rowStride + x * plane.pixelStride
            if (index >= 0 && index < buffer.limit()) {
                sum += buffer.get(index).toInt() and 0xFF
                count++
            }
            x += 4
        }
        y += 4
    }
    return if (count == 0) 0f else sum / (count * 255f)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManualPage(modifier: Modifier) {
    var entry by remember { mutableStateOf("") }
    var decoded by remember { mutableStateOf("") }
    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text(
            "Type dots as . and dashes as -. Leave a space between letters and / between words.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = entry,
            onValueChange = { entry = it.take(400) },
            label = { Text("Dots and dashes") },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        TextButton(onClick = { decoded = MorseCode.decode(entry) }) { Text("Decode") }
        if (decoded.isNotEmpty()) Text(decoded, style = MaterialTheme.typography.headlineSmall)
        Text("Reference", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            MorseCode.reference.forEach { (label, pattern) ->
                Text("$label  $pattern", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
