package com.example.arkmobile.ui.home

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.material3.MaterialTheme
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.arkmobile.MenuItem
import com.example.arkmobile.R
import com.example.arkmobile.ui.arkDarkColorScheme
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/**
 * Renders the home dashboard on the host so the Compose screen can be compared
 * pixel by pixel against the captured legacy View baseline.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xxhdpi", application = Application::class)
class MainActivityScreenshotTest {

    @Test
    fun captureHome_01_initial() {
        captureHome("captureHome_01_initial")
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xxhdpi")
    fun captureHome_02_compact() {
        captureHome("captureHome_02_compact")
    }

    private fun captureHome(fileName: String) {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = controller.get()
        activity.setTheme(R.style.Theme_ArkMobile)
        controller.setup()
        activity.setContent {
            MaterialTheme(colorScheme = arkDarkColorScheme()) {
                MainScreen(
                    state = MainUiState(items = menuItems(), batteryLevel = 78),
                    onItemClick = {},
                    onBannerClick = {},
                )
            }
        }

        val metrics = activity.resources.displayMetrics
        val widthPx = metrics.widthPixels
        val heightPx = metrics.heightPixels
        val root = activity.findViewById<View>(android.R.id.content)
        repeat(3) {
            ShadowLooper.idleMainLooper()
            root.measure(
                View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY),
            )
            root.layout(0, 0, widthPx, heightPx)
            ShadowLooper.idleMainLooper()
        }

        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(ContextCompat.getColor(activity, R.color.bg_dark))
        root.draw(canvas)
        saveScreenshot(bitmap, fileName)
    }

    private fun menuItems(): List<MenuItem> = listOf(
        MenuItem("ai_chat", R.string.menu_ai_chat, R.drawable.tile_ai_chat, tintIcon = false),
        MenuItem("comms", R.string.menu_comms, R.drawable.tile_comms, tintIcon = false),
        MenuItem("offline_maps", R.string.menu_maps, R.drawable.tile_maps, tintIcon = false),
        MenuItem("identify", R.string.menu_identify, R.drawable.tile_identify, tintIcon = false),
        MenuItem("tools", R.string.menu_tools, R.drawable.tile_tools, tintIcon = false),
        MenuItem("red_filter", R.string.menu_red_filter, R.drawable.tile_red_filter, tintIcon = false),
        MenuItem("my_library", R.string.menu_my_library, R.drawable.tile_library, tintIcon = false),
        MenuItem("locker", R.string.menu_locker, R.drawable.tile_locker, tintIcon = false),
        MenuItem("settings", R.string.menu_settings, R.drawable.tile_settings, tintIcon = false),
        MenuItem("download_center", R.string.menu_download_center, R.drawable.tile_download, tintIcon = false),
    )

    private fun saveScreenshot(bitmap: Bitmap, fileName: String) {
        val localDir = File("build/outputs/screenshots/${this::class.java.simpleName}")
        if (!localDir.exists()) {
            localDir.mkdirs()
        }
        val file = File(localDir, "$fileName.png")
        try {
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            println("SCREENSHOT_DIR: ${localDir.absolutePath}")
        } catch (e: IOException) {
            e.printStackTrace()
        }
    }
}
