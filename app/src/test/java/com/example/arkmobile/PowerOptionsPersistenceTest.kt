package com.example.arkmobile

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.arkmobile.ai.resource.PowerProfile
import com.example.arkmobile.ai.resource.PowerSettings
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class PowerOptionsPersistenceTest {

    private lateinit var context: Context

    @Before
    fun clearPrefs() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("ark_mobile_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun defaultsToBalancedRecommendedChoices() {
        assertEquals(PowerSettings(), SettingsManager(context).powerSettings())
        assertEquals(PowerProfile.BALANCED, SettingsManager(context).powerSettings().profile)
    }

    @Test
    fun allFourProfilesAndBatteryChoicesPersistAcrossInstances() {
        for (profile in PowerProfile.entries) {
            val choices = PowerSettings(
                profile = profile,
                preferIntensiveWhileCharging = profile != PowerProfile.BATTERY_SAVER,
                reduceBelowThreshold = profile != PowerProfile.HIGH_PERFORMANCE,
                batteryThresholdPercent = 55,
                restrictBackgroundWhenNotCharging = profile == PowerProfile.ADAPTIVE,
            )
            SettingsManager(context).savePowerSettings(choices)
            val reloaded = SettingsManager(context).powerSettings()
            assertEquals(choices, reloaded)
        }
    }

    @Test
    fun thresholdsAreClampedAndUnknownProfileFallsBackToBalanced() {
        SettingsManager(context).savePowerSettings(
            PowerSettings(
                profile = PowerProfile.ADAPTIVE,
                batteryThresholdPercent = 1,
            ),
        )
        val low = SettingsManager(context).powerSettings()
        assertEquals(PowerSettings.MIN_THRESHOLD, low.batteryThresholdPercent)

        SettingsManager(context).savePowerSettings(
            PowerSettings(
                profile = PowerProfile.ADAPTIVE,
                batteryThresholdPercent = 500,
            ),
        )
        val high = SettingsManager(context).powerSettings()
        assertEquals(PowerSettings.MAX_THRESHOLD, high.batteryThresholdPercent)

        context.getSharedPreferences("ark_mobile_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("key_power_profile", "NOT_A_PROFILE")
            .commit()
        assertEquals(PowerProfile.BALANCED, SettingsManager(context).powerSettings().profile)
    }
}
