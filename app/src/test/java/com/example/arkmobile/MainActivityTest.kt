package com.example.arkmobile

import android.app.Application
import android.os.BatteryManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import com.example.arkmobile.comms.CommsActivity
import com.example.arkmobile.library.DownloadCenterActivity
import com.example.arkmobile.map.MapViewerActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [36],
    qualifiers = "w360dp-h800dp-xxhdpi",
    application = MainActivityTest.TestApp::class,
)
class MainActivityTest {

    /**
     * Replaces the Hilt application. WorkManager is initialized once per JVM, so
     * later tests reuse the instance created by the first test.
     */
    class TestApp : Application() {
        override fun onCreate() {
            super.onCreate()
            try {
                WorkManager.initialize(this, Configuration.Builder().build())
            } catch (_: IllegalStateException) {
                // Already initialized by an earlier test in this JVM.
            }
        }
    }

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val activity: MainActivity
        get() = composeRule.activity

    @Test
    fun showsDashboardTilesBatteryAndStatus() {
        val level = (activity.getSystemService(BatteryManager::class.java)
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)).coerceIn(0, 100)
        composeRule.onNodeWithText(activity.getString(R.string.status_battery, level))
            .assertIsDisplayed()
        composeRule.onNodeWithText(activity.getString(R.string.status_field_mode))
            .assertIsDisplayed()
        listOf(
            R.string.menu_ai_chat,
            R.string.menu_comms,
            R.string.menu_maps,
            R.string.menu_identify,
            R.string.menu_tools,
            R.string.menu_red_filter,
            R.string.menu_my_library,
            R.string.menu_locker,
            R.string.menu_settings,
            R.string.menu_download_center,
        ).forEach { titleRes ->
            composeRule.onNodeWithContentDescription(activity.getString(titleRes))
                .assertIsDisplayed()
        }
    }

    @Test
    fun bannerOpensBible() {
        composeRule.onNodeWithContentDescription(activity.getString(R.string.logo_content_description))
            .performClick()
        val started = shadowOf(activity).nextStartedActivity
        assertNotNull(started)
        assertEquals(
            com.example.arkmobile.bible.BibleActivity::class.java.name,
            started.component?.className,
        )
        assertFalse(started.getBooleanExtra("extra_red_filter_active", true))
    }

    @Test
    fun aiChatTileOpensChat() {
        composeRule.onNodeWithContentDescription(activity.getString(R.string.menu_ai_chat))
            .performClick()
        val started = shadowOf(activity).nextStartedActivity
        assertNotNull(started)
        assertEquals(AiChatActivity::class.java.name, started.component?.className)
        assertFalse(started.getBooleanExtra("extra_identify_mode", false))
    }

    @Test
    fun identifyTileOpensChatInIdentifyMode() {
        composeRule.onNodeWithContentDescription(activity.getString(R.string.menu_identify))
            .performClick()
        val started = shadowOf(activity).nextStartedActivity
        assertNotNull(started)
        assertEquals(AiChatActivity::class.java.name, started.component?.className)
        assertTrue(started.getBooleanExtra("extra_identify_mode", false))
    }

    @Test
    fun remainingTilesOpenTheirDestinations() {
        val expected = listOf(
            R.string.menu_comms to CommsActivity::class.java.name,
            R.string.menu_maps to MapViewerActivity::class.java.name,
            R.string.menu_tools to com.example.arkmobile.calculator.ToolsActivity::class.java.name,
            R.string.menu_my_library to LibraryActivity::class.java.name,
            R.string.menu_locker to com.example.arkmobile.locker.ui.LockerActivity::class.java.name,
            R.string.menu_download_center to DownloadCenterActivity::class.java.name,
        )
        expected.forEach { (titleRes, className) ->
            composeRule.onNodeWithContentDescription(activity.getString(titleRes))
                .performClick()
            val started = shadowOf(activity).nextStartedActivity
            assertNotNull("No activity started for $className", started)
            assertEquals(className, started.component?.className)
        }
    }

    @Test
    fun settingsTileLaunchesSettingsForResult() {
        composeRule.onNodeWithContentDescription(activity.getString(R.string.menu_settings))
            .performClick()
        val started = shadowOf(activity).nextStartedActivity
        assertNotNull(started)
        assertEquals(SettingsActivity::class.java.name, started.component?.className)
    }

    @Test
    fun redFilterTileTogglesSettingAndShowsToast() {
        val settings = SettingsManager(activity)
        val tile = activity.getString(R.string.menu_red_filter)
        assertFalse(settings.isRedFilterActive)

        composeRule.onNodeWithContentDescription(tile).performClick()
        assertTrue(settings.isRedFilterActive)
        assertEquals("Red Filter Enabled", ShadowToast.getTextOfLatestToast())

        composeRule.onNodeWithContentDescription(tile).performClick()
        assertFalse(settings.isRedFilterActive)
        assertEquals("Red Filter Disabled", ShadowToast.getTextOfLatestToast())
    }
}
