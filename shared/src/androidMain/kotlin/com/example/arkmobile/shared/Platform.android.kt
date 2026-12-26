
package com.example.arkmobile.shared

import android.content.ClipData
import android.os.Handler
import android.os.Looper
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.StatFs
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import com.example.arkmobile.shared.identify.AndroidPlantPlatform
import com.example.arkmobile.shared.identify.PlantEngineState
import com.example.arkmobile.shared.library.AndroidLibrary
import com.example.arkmobile.shared.library.ArkLibrary
import com.example.arkmobile.shared.model.AndroidModelPlatform
import com.example.arkmobile.shared.model.ModelPlatform
import kotlin.concurrent.thread
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily

actual fun condensedFontFamily(): FontFamily =
    FontFamily(Typeface.create("sans-serif-condensed", Typeface.NORMAL))

@Composable
actual fun rememberBatteryPercent(): Int {
    val context = LocalContext.current
    return remember(context) {
        val manager = context.getSystemService(BatteryManager::class.java)
        manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
    }
}

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    androidx.activity.compose.BackHandler(enabled = enabled, onBack = onBack)
}

@Composable
actual fun rememberTextCopier(): (String) -> Unit {
    val context = LocalContext.current
    return { text ->
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("Ark note", text))
    }
}

@Composable
actual fun rememberShareText(): (String) -> Unit {
    val context = LocalContext.current
    return { text ->
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(send, null))
    }
}

@Composable
actual fun rememberFreeStorage(): String {
    val context = LocalContext.current
    return remember(context) {
        val bytes = StatFs(context.filesDir.absolutePath).availableBytes
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        if (gb >= 1.0) {
            val tenths = (gb * 10).toLong() / 10.0
            tenths.toString() + " GB"
        } else {
            (bytes / (1024.0 * 1024.0)).toLong().toString() + " MB"
        }
    }
}

private val uiHandler = Handler(Looper.getMainLooper())

actual fun launchBackground(block: () -> Unit) {
    thread(name = "ark-model", isDaemon = true) { block() }
}

actual fun onUi(block: () -> Unit) {
    if (Looper.myLooper() == Looper.getMainLooper()) block() else uiHandler.post(block)
}

actual fun engineThreads(): Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)

@Composable
actual fun rememberModelPlatform(): ModelPlatform {
    val context = LocalContext.current
    return remember(context) { AndroidModelPlatform(context.applicationContext) }
}

@Composable
actual fun rememberLibrary(): ArkLibrary {
    val context = LocalContext.current
    val library = remember(context) { AndroidLibrary(context.applicationContext) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        launchBackground { library.importUris(uris) }
    }
    SideEffect { library.picker = { launcher.launch(arrayOf("*/*")) } }
    return library
}

@Composable
actual fun rememberPlantEngine(): PlantEngineState {
    val context = LocalContext.current
    return remember(context) { PlantEngineState(AndroidPlantPlatform(context.applicationContext)) }
}
