package com.example.arkmobile.shared

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.example.arkmobile.shared.generated.resources.Res
import com.example.arkmobile.shared.generated.resources.identify_camera_button
import com.example.arkmobile.shared.generated.resources.identify_cancel
import com.example.arkmobile.shared.generated.resources.identify_no_camera
import org.jetbrains.compose.resources.stringResource
import java.io.File

@Composable
actual fun PlantCameraScreen(onPhoto: (String) -> Unit, onCancel: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = context as? ComponentActivity
    val missing = stringResource(Res.string.identify_no_camera)
    var allowed by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = granted
        if (!granted) onCancel()
    }
    val preview = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val capture = remember {
        ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
    }
    DisposableEffect(allowed, activity) {
        if (!allowed || activity == null) {
            if (activity == null) onCancel()
            else request.launch(Manifest.permission.CAMERA)
            return@DisposableEffect onDispose { }
        }
        val future = ProcessCameraProvider.getInstance(context)
        val listener = Runnable {
            runCatching {
                val provider = future.get()
                val cameraPreview = Preview.Builder().build().also { it.surfaceProvider = preview.surfaceProvider }
                provider.unbindAll()
                provider.bindToLifecycle(activity, CameraSelector.DEFAULT_BACK_CAMERA, cameraPreview, capture)
            }
        }
        future.addListener(listener, ContextCompat.getMainExecutor(context))
        onDispose {
            runCatching { future.get().unbindAll() }
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (allowed) {
            AndroidView(factory = { preview }, modifier = Modifier.fillMaxSize())
            Row(Modifier.align(Alignment.BottomCenter).padding(16.dp)) {
                TextButton(onClick = onCancel) { Text(stringResource(Res.string.identify_cancel), color = ArkAccent) }
                TextButton(onClick = {
                    val dir = File(context.filesDir, "identify").apply { mkdirs() }
                    val photo = File(dir, "capture_${System.currentTimeMillis()}.jpg")
                    val main = ContextCompat.getMainExecutor(context)
                    capture.takePicture(
                        ImageCapture.OutputFileOptions.Builder(photo).build(),
                        main,
                        object : ImageCapture.OnImageSavedCallback {
                            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                onPhoto(photo.absolutePath)
                            }
                            override fun onError(exception: ImageCaptureException) {
                                onCancel()
                            }
                        },
                    )
                }) { Text(stringResource(Res.string.identify_camera_button), color = ArkAccent) }
            }
        } else {
            Text(missing, color = ArkText, modifier = Modifier.align(Alignment.Center))
        }
    }
}
