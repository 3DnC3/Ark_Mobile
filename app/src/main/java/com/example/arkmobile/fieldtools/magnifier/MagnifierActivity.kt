package com.example.arkmobile.fieldtools.magnifier

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.ZoomState
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.arkmobile.R
import com.example.arkmobile.fieldtools.FieldToolActivity
import com.example.arkmobile.fieldtools.FieldToolScaffold
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class MagnifierActivity : FieldToolActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setToolContent { MagnifierScreen(onBack = { finish() }) }
    }

    override fun onDestroy() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onDestroy()
    }
}

@Composable
private fun MagnifierScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
    }
    FieldToolScaffold("Magnifier", onBack = onBack) { padding ->
        if (!granted) {
            Column(Modifier.padding(padding).padding(16.dp)) {
                Text(
                    "The magnifier uses the camera on this phone. ARK does not save a picture unless you tap Save, and nothing is uploaded.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { permission.launch(Manifest.permission.CAMERA) }) {
                    Text("Use the camera")
                }
            }
        } else {
            MagnifierCamera(Modifier.padding(padding).fillMaxSize())
        }
    }
}

@Composable
private fun MagnifierCamera(modifier: Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val amber = colorResource(R.color.amber_accent)
    val preview = remember {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
    }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var capture by remember { mutableStateOf<ImageCapture?>(null) }
    var ready by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var hasFlash by remember { mutableStateOf(false) }
    var torchOn by remember { mutableStateOf(false) }
    var zoomMin by remember { mutableFloatStateOf(1f) }
    var zoomMax by remember { mutableFloatStateOf(1f) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var exposureMin by remember { mutableFloatStateOf(0f) }
    var exposureMax by remember { mutableFloatStateOf(0f) }
    var exposure by remember { mutableFloatStateOf(0f) }
    var frozen by remember { mutableStateOf<Bitmap?>(null) }
    var status by remember { mutableStateOf("Tap the picture to focus.") }
    var focusAt by remember { mutableStateOf<Offset?>(null) }
    val torchWanted = rememberUpdatedState(torchOn)
    val still = remember(frozen) { frozen?.asImageBitmap() }

    DisposableEffect(lifecycle) {
        val future = ProcessCameraProvider.getInstance(context)
        val cancelled = AtomicBoolean(false)
        var boundCamera: Camera? = null
        val zoomObserver = Observer<ZoomState> { state ->
            zoomMin = state.minZoomRatio
            zoomMax = state.maxZoomRatio.coerceAtLeast(state.minZoomRatio + 0.01f)
        }
        var observingZoom = false
        val listener = Runnable {
            if (cancelled.get()) return@Runnable
            val provider = runCatching { future.get() }.getOrNull() ?: return@Runnable
            val previewUse = Preview.Builder().build().also { it.surfaceProvider = preview.surfaceProvider }
            val photo = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .build()
            val bound = runCatching {
                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycle,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    previewUse,
                    photo,
                )
            }.getOrNull()
            if (bound == null) {
                failed = true
                status = "This camera could not be opened."
                return@Runnable
            }
            boundCamera = bound
            camera = bound
            capture = photo
            hasFlash = bound.cameraInfo.hasFlashUnit()
            val range = bound.cameraInfo.exposureState.exposureCompensationRange
            exposureMin = range.lower.toFloat()
            exposureMax = range.upper.toFloat()
            exposure = bound.cameraInfo.exposureState.exposureCompensationIndex.toFloat()
            bound.cameraInfo.zoomState.value?.let { state ->
                zoomMin = state.minZoomRatio
                zoomMax = state.maxZoomRatio.coerceAtLeast(state.minZoomRatio + 0.01f)
                zoom = state.zoomRatio.coerceIn(zoomMin, zoomMax)
            }
            bound.cameraInfo.zoomState.observe(lifecycle, zoomObserver)
            observingZoom = true
            if (hasFlash && torchWanted.value) bound.cameraControl.enableTorch(true)
            ready = true
        }
        future.addListener(listener, ContextCompat.getMainExecutor(context))
        onDispose {
            cancelled.set(true)
            if (observingZoom) boundCamera?.cameraInfo?.zoomState?.removeObserver(zoomObserver)
            runCatching { boundCamera?.cameraControl?.enableTorch(false) }
            if (future.isDone) runCatching { future.get().unbindAll() }
            camera = null
            capture = null
        }
    }

    Column(modifier) {
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .pointerInput(preview) {
                    detectTapGestures { offset ->
                        val active = camera ?: return@detectTapGestures
                        val point = preview.meteringPointFactory.createPoint(offset.x, offset.y)
                        val action = FocusMeteringAction.Builder(
                            point,
                            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE,
                        ).setAutoCancelDuration(4, TimeUnit.SECONDS).build()
                        active.cameraControl.startFocusAndMetering(action)
                        focusAt = offset
                        status = "Focusing."
                    }
                },
        ) {
            AndroidView(factory = { preview }, modifier = Modifier.fillMaxSize())
            if (still != null) {
                Image(
                    bitmap = still,
                    contentDescription = "Frozen frame",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            val mark = focusAt
            if (mark != null && still == null) {
                Canvas(Modifier.fillMaxSize()) {
                    drawCircle(amber, radius = 28.dp.toPx(), center = mark, style = androidx.compose.ui.graphics.drawscope.Stroke(3f))
                }
            }
        }
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (failed) {
                Text("The magnifier needs a working camera.", color = MaterialTheme.colorScheme.error)
            }
            if (ready && zoomMax > zoomMin + 0.05f) {
                Text("Magnification ${String.format(java.util.Locale.US, "%.1f", zoom)}x")
                Slider(
                    value = zoom.coerceIn(zoomMin, zoomMax),
                    onValueChange = { value ->
                        zoom = value
                        camera?.cameraControl?.setZoomRatio(value)
                    },
                    valueRange = zoomMin..zoomMax,
                )
            } else if (ready) {
                Text("This camera has one zoom level.", style = MaterialTheme.typography.bodySmall)
            }
            if (ready && exposureMax > exposureMin) {
                Text("Brightness")
                Slider(
                    value = exposure.coerceIn(exposureMin, exposureMax),
                    onValueChange = { value ->
                        exposure = value
                        camera?.cameraControl?.setExposureCompensationIndex(value.toInt())
                    },
                    valueRange = exposureMin..exposureMax,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (hasFlash) {
                    TextButton(onClick = {
                        val next = !torchOn
                        camera?.cameraControl?.enableTorch(next)
                        torchOn = next
                        status = if (next) "Light is on." else "Light is off."
                    }) { Text(if (torchOn) "Light off" else "Light") }
                }
                TextButton(
                    onClick = {
                        val photo = capture
                        if (photo == null) {
                            status = "The camera is not ready."
                            return@TextButton
                        }
                        val frame = File(context.cacheDir, "magnifier-frame.jpg")
                        val options = ImageCapture.OutputFileOptions.Builder(frame).build()
                        photo.takePicture(
                            options,
                            ContextCompat.getMainExecutor(context),
                            object : ImageCapture.OnImageSavedCallback {
                                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                    val bitmap = BitmapFactory.decodeFile(frame.absolutePath)
                                    frame.delete()
                                    if (bitmap == null) {
                                        status = "Could not freeze that frame."
                                    } else {
                                        frozen = bitmap
                                        status = "Frozen. Save keeps a copy. Live returns to the camera."
                                    }
                                }

                                override fun onError(exception: ImageCaptureException) {
                                    frame.delete()
                                    status = "Could not freeze that frame."
                                }
                            },
                        )
                    },
                    enabled = ready && frozen == null,
                ) { Text("Freeze") }
                TextButton(onClick = { frozen = null; status = "Live." }, enabled = frozen != null) { Text("Live") }
                TextButton(
                    onClick = {
                        val bitmap = frozen
                        if (bitmap == null) {
                            status = "Freeze a frame before saving."
                            return@TextButton
                        }
                        status = savePicture(context, bitmap)
                    },
                    enabled = frozen != null,
                ) { Text("Save") }
            }
        }
    }
}

private fun savePicture(context: android.content.Context, bitmap: Bitmap): String {
    val name = "ARK-magnifier-${System.currentTimeMillis()}.jpg"
    val saved = runCatching {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ARK")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("insert")
        resolver.openOutputStream(uri)?.use { out ->
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)) error("compress")
        } ?: error("stream")
        if (Build.VERSION.SDK_INT >= 29) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            "Saved to Pictures/ARK."
        } else {
            "Saved to the gallery."
        }
    }
    if (saved.isSuccess) return saved.getOrThrow()
    val dir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir
    val file = File(dir, name)
    val wrote = runCatching {
        FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out) }
    }.getOrDefault(false)
    return if (wrote) "Saved in the app pictures folder." else "Could not save the picture."
}
