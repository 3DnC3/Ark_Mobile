package com.example.arkmobile.identify

import com.example.arkmobile.ArkActivity


import com.example.arkmobile.TopToast
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.example.arkmobile.R
import java.io.File

/**
 * Full-screen CameraX capture for Identify. Returns the saved JPEG path via
 * [EXTRA_PHOTO_PATH] on RESULT_OK. In-app capture is used instead of the
 * system camera intent because some OEM camera apps ignore EXTRA_OUTPUT
 * FileProvider URIs (observed on the LM-V600: capture silently lost), and
 * the thumbnail-only contract starves pill-imprint reading.
 */
class IdentifyCameraActivity : ArkActivity() {

    private var imageCapture: ImageCapture? = null
    private var pendingCapture: File? = null
    private var acceptedCapture = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val previewView = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        val captureButton = Button(this).apply {
            text = getString(R.string.identify_capture_button)
            textSize = 16f
            setTextColor(Color.rgb(255, 197, 90))
            setOnClickListener { takePhoto() }
        }
        val cancelButton = Button(this).apply {
            text = getString(R.string.identify_cancel_button)
            setOnClickListener {
                setResult(RESULT_CANCELED)
                finish()
            }
        }
        val bottomBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }
        bottomBar.addView(cancelButton)
        val captureParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = dp(24) }
        bottomBar.addView(captureButton, captureParams)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        root.addView(
            previewView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        root.addView(
            bottomBar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ),
        )
        setContentView(root)
        bindCamera(previewView)
    }

    override fun onDestroy() {
        if (!acceptedCapture) {
            deleteUnusableCapture(pendingCapture?.absolutePath, filesDir, accepted = false)
            pendingCapture = null
        }
        super.onDestroy()
    }

    private fun bindCamera(previewView: PreviewView) {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener(
            {
                val provider = providerFuture.get()
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .build()
                imageCapture = capture
                try {
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        this,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        capture,
                    )
                } catch (throwable: Throwable) {
                    IdentifyLog.write(this, "camera bind failed ${throwable.javaClass.simpleName}: ${throwable.message}")
                    TopToast.makeText(this, getString(R.string.identify_no_camera), Toast.LENGTH_LONG).show()
                    finish()
                }
            },
            ContextCompat.getMainExecutor(this),
        )
    }

    private fun takePhoto() {
        val capture = imageCapture ?: return
        val dir = File(filesDir, "identify").apply { mkdirs() }
        val photo = File(dir, "capture_${System.currentTimeMillis()}.jpg")
        pendingCapture = photo
        acceptedCapture = false
        val options = ImageCapture.OutputFileOptions.Builder(photo).build()
        capture.takePicture(
            options,
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    IdentifyLog.write(
                        this@IdentifyCameraActivity,
                        "captured ${photo.absolutePath} (${photo.length()} bytes)",
                    )
                    if (isDestroyed || !photo.isFile || photo.length() <= 0L) {
                        deleteUnusableCapture(photo.absolutePath, filesDir, accepted = false)
                        pendingCapture = null
                        if (!isDestroyed) {
                            setResult(RESULT_CANCELED)
                            finish()
                        }
                        return
                    }
                    acceptedCapture = true
                    pendingCapture = null
                    setResult(RESULT_OK, Intent().putExtra(EXTRA_PHOTO_PATH, photo.absolutePath))
                    finish()
                }

                override fun onError(exception: ImageCaptureException) {
                    IdentifyLog.write(
                        this@IdentifyCameraActivity,
                        "capture failed ${exception.imageCaptureError}: ${exception.message}",
                    )
                    deleteUnusableCapture(photo.absolutePath, filesDir, accepted = false)
                    pendingCapture = null
                    TopToast.makeText(
                        this@IdentifyCameraActivity,
                        getString(R.string.identify_no_camera),
                        Toast.LENGTH_LONG,
                    ).show()
                    setResult(RESULT_CANCELED)
                    finish()
                }
            },
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_PHOTO_PATH = "extra_photo_path"

        fun createIntent(context: Context): Intent =
            Intent(context, IdentifyCameraActivity::class.java)
    }
}
