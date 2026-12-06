package com.example.arkmobile

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.activity.result.contract.ActivityResultContract

/**
 * Camera capture that returns the in-memory picture.
 * No output file is given to the camera app.
 */
class IdentifyPreviewContract : ActivityResultContract<Void?, Bitmap?>() {

    override fun createIntent(context: Context, input: Void?): Intent {
        return Intent(MediaStore.ACTION_IMAGE_CAPTURE)
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Bitmap? {
        return intent?.extras?.get("data") as? Bitmap
    }
}
