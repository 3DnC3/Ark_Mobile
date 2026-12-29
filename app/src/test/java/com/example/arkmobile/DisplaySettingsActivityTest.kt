package com.example.arkmobile

import android.content.Context
import android.widget.RadioButton
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.switchmaterial.SwitchMaterial
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "w360dp-h800dp-xxhdpi")
class DisplaySettingsActivityTest {

    @Before
    fun reset() {
        RuntimeEnvironment.getApplication()
            .getSharedPreferences("ark_mobile_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun redFilterAndRestoreDoNotTouchOtherSettings() {
        val activity = Robolectric.buildActivity(DisplaySettingsActivity::class.java).setup().get()
        SettingsManager(activity).wirelessShutdownRequested = true
        val screen = SettingsManager(activity).screenBrightness

        activity.findViewById<SwitchMaterial>(R.id.switch_red_filter).isChecked = true
        activity.findViewById<SwitchMaterial>(R.id.switch_outdoor).isChecked = true

        assertEquals(screen, SettingsManager(activity).screenBrightness, 0.001f)
        assertEquals(RedFilter.DEFAULT_BRIGHTNESS, SettingsManager(activity).redFilterBrightness, 0.001f)
        assertTrue(SettingsManager(activity).isRedFilterActive)
        assertTrue(SettingsManager(activity).outdoorVisibility)

        activity.findViewById<android.view.View>(R.id.btn_preset_low).performClick()
        assertEquals(DisplaySchedule.PRESET_LOW, SettingsManager(activity).screenBrightness, 0.001f)
        assertEquals(RedFilter.DEFAULT_BRIGHTNESS, SettingsManager(activity).redFilterBrightness, 0.001f)
        assertFalse(SettingsManager(activity).automaticBrightness)

        activity.findViewById<android.view.View>(R.id.btn_restore_display).performClick()
        assertTrue(SettingsManager(activity).wirelessShutdownRequested)
        assertFalse(SettingsManager(activity).isRedFilterActive)
        assertFalse(SettingsManager(activity).outdoorVisibility)
        assertEquals(ScreenDisplay.DEFAULT_LEVEL, SettingsManager(activity).screenBrightness, 0.001f)
        assertEquals(DisplaySchedule.ThemeMode.ALWAYS_DARK, SettingsManager(activity).displayThemeMode)
        activity.finish()
    }

    @Test
    fun lightThemeChoiceIsSaved() {
        val activity = Robolectric.buildActivity(DisplaySettingsActivity::class.java).setup().get()
        activity.findViewById<RadioButton>(R.id.radio_theme_light).isChecked = true
        assertEquals(DisplaySchedule.ThemeMode.ALWAYS_LIGHT, SettingsManager(activity).displayThemeMode)
        assertTrue(activity.findViewById<RadioButton>(R.id.radio_theme_light).isChecked)
        activity.finish()
    }
}
