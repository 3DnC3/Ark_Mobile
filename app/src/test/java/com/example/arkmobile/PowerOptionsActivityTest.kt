package com.example.arkmobile

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.arkmobile.ai.resource.PowerProfile
import com.example.arkmobile.ai.resource.PowerResourceManager
import com.google.android.material.slider.Slider
import com.google.android.material.switchmaterial.SwitchMaterial
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xxhdpi")
class PowerOptionsActivityTest {

    private lateinit var context: Context

    @Before
    fun clearPrefs() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("ark_mobile_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        PowerResourceManager.onPowerSettingsChanged()
    }

    @Test
    fun selectingProfilesSavesEachChoiceAndUpdatesTheStatus() {
        val controller = Robolectric.buildActivity(PowerOptionsActivity::class.java).setup()
        val activity = controller.get()
        val settings = SettingsManager(activity)
        val holder = activity.findViewById<LinearLayout>(R.id.profile_holder)
        val rows = (0 until holder.childCount)
            .map { holder.getChildAt(it) }
            .filter { it.findViewById<TextView>(R.id.tv_radio_title) != null }

        for ((profile, title) in listOf(
            PowerProfile.BATTERY_SAVER to "Battery Saver",
            PowerProfile.HIGH_PERFORMANCE to "High Performance",
            PowerProfile.ADAPTIVE to "Adaptive (Automatic)",
            PowerProfile.BALANCED to "Balanced (Recommended)",
        )) {
            val row = rows.first {
                it.findViewById<TextView>(R.id.tv_radio_title).text.toString() == title
            }
            row.performClick()
            assertEquals(profile, settings.powerSettings().profile)
            val status = activity.findViewById<TextView>(R.id.tv_power_status_profile).text.toString()
            assertTrue(
                status.contains(
                    activity.getString(
                        when (profile) {
                            PowerProfile.BATTERY_SAVER -> R.string.power_profile_battery_saver_title
                            PowerProfile.BALANCED -> R.string.power_profile_balanced_title
                            PowerProfile.HIGH_PERFORMANCE -> R.string.power_profile_high_performance_title
                            PowerProfile.ADAPTIVE -> R.string.power_profile_adaptive_title
                        },
                    ),
                ),
            )
            val checked = rows.count { rowToggle(it)?.isChecked == true }
            assertEquals(1, checked)
        }

        val effect = activity.findViewById<TextView>(R.id.tv_power_status_effect).text.toString()
        assertTrue(effect.isNotBlank())
        controller.pause().stop().destroy()
    }

    @Test
    fun batterySwitchesAndThresholdSliderPersistAndRefreshTheLabel() {
        val controller = Robolectric.buildActivity(PowerOptionsActivity::class.java).setup()
        val activity = controller.get()
        val settings = SettingsManager(activity)

        val prefer = activity.findViewById<SwitchMaterial>(R.id.switch_power_prefer_charging)
        val reduce = activity.findViewById<SwitchMaterial>(R.id.switch_power_reduce_threshold)
        val restrict = activity.findViewById<SwitchMaterial>(R.id.switch_power_restrict_not_charging)
        val slider = activity.findViewById<Slider>(R.id.slider_power_threshold)
        val label = activity.findViewById<TextView>(R.id.tv_power_threshold_label)

        assertTrue(prefer.isChecked)
        assertTrue(reduce.isChecked)
        assertEquals(false, restrict.isChecked)
        assertEquals("Reduce background below: 30%", label.text.toString())

        prefer.performClick()
        assertEquals(false, settings.powerSettings().preferIntensiveWhileCharging)
        restrict.performClick()
        assertEquals(true, settings.powerSettings().restrictBackgroundWhenNotCharging)

        reduce.performClick()
        assertEquals(false, settings.powerSettings().reduceBelowThreshold)
        assertEquals(false, slider.isEnabled)

        reduce.performClick()
        assertTrue(settings.powerSettings().reduceBelowThreshold)
        assertTrue(slider.isEnabled)
        slider.value = 55f
        assertEquals(55, settings.powerSettings().batteryThresholdPercent)
        assertEquals("Reduce background below: 55%", label.text.toString())

        // The saved choices are visible again after the screen is recreated.
        controller.pause().stop().destroy()
        val recreated = Robolectric.buildActivity(PowerOptionsActivity::class.java).setup().get()
        assertEquals(false, recreated.findViewById<SwitchMaterial>(R.id.switch_power_prefer_charging).isChecked)
        assertEquals(true, recreated.findViewById<SwitchMaterial>(R.id.switch_power_restrict_not_charging).isChecked)
        assertEquals(55f, recreated.findViewById<Slider>(R.id.slider_power_threshold).value)
    }

    private fun rowToggle(view: View): SwitchMaterial? {
        if (view is SwitchMaterial) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                rowToggle(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }
}
