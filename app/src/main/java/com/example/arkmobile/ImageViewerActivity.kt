package com.example.arkmobile

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.os.Bundle
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import kotlin.math.max

/**
 * Full-screen picture with two-finger pinch zoom and drag.
 */
class ImageViewerActivity : AppCompatActivity() {

    private var bitmap: Bitmap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
        val file = File(path)
        if (!file.isFile) {
            finish()
            return
        }
        val decoded = decode(file)
        if (decoded == null) {
            finish()
            return
        }
        bitmap = decoded
        val image = ImageView(this).apply {
            setImageBitmap(decoded)
            scaleType = ImageView.ScaleType.MATRIX
            setBackgroundColor(Color.BLACK)
            contentDescription = file.name
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(image, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ))
        }
        setContentView(root)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        image.post { fit(image) }
        attachGestures(image)
    }

    override fun onDestroy() {
        bitmap?.recycle()
        bitmap = null
        super.onDestroy()
    }

    private fun fit(image: ImageView) {
        val picture = bitmap ?: return
        if (image.width <= 0 || image.height <= 0 || picture.width <= 0) return
        val scale = minOf(
            image.width.toFloat() / picture.width,
            image.height.toFloat() / picture.height,
        )
        val matrix = Matrix()
        matrix.postScale(scale, scale)
        matrix.postTranslate(
            (image.width - picture.width * scale) / 2f,
            (image.height - picture.height * scale) / 2f,
        )
        image.imageMatrix = matrix
    }

    private fun attachGestures(image: ImageView) {
        val matrix = Matrix()
        val detector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                matrix.set(image.imageMatrix)
                val factor = detector.scaleFactor
                matrix.postScale(factor, factor, detector.focusX, detector.focusY)
                image.imageMatrix = matrix
                return true
            }
        })
        var lastX = 0f
        var lastY = 0f
        image.setOnTouchListener { _, event ->
            detector.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = event.x
                    lastY = event.y
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!detector.isInProgress && event.pointerCount == 1) {
                        matrix.set(image.imageMatrix)
                        matrix.postTranslate(event.x - lastX, event.y - lastY)
                        image.imageMatrix = matrix
                    }
                    lastX = event.x
                    lastY = event.y
                }
            }
            true
        }
    }

    private fun decode(file: File): Bitmap? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val limit = 2048
        while (bounds.outWidth / sample > limit || bounds.outHeight / sample > limit) sample *= 2
        val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = max(1, sample) }
        return android.graphics.BitmapFactory.decodeFile(file.absolutePath, options)
    }

    companion object {
        private const val EXTRA_PATH = "image_path"

        fun createIntent(context: Context, path: String): Intent =
            Intent(context, ImageViewerActivity::class.java).putExtra(EXTRA_PATH, path)
    }
}
