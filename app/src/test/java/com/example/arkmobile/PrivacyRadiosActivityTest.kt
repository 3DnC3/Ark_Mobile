package com.example.arkmobile

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.switchmaterial.SwitchMaterial
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "w360dp-h800dp-xxhdpi")
class PrivacyRadiosActivityTest {

    @Before
    fun resetPhone() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("ark_mobile_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        Settings.Global.putInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0)
        shadowOf(app).denyPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
    }

    @Test
    fun screenUsesTheCommunicationsNameWithoutAWirelessShutdownSwitch() {
        val activity = Robolectric.buildActivity(PrivacyRadiosActivity::class.java).setup().get()

        assertEquals(
            "Communications & Connectivity",
            activity.findViewById<TextView>(R.id.tv_privacy_header).text.toString(),
        )
        val intro = activity.findViewById<TextView>(R.id.tv_privacy_intro).text.toString()
        assertFalse(intro.contains("Wireless Shutdown"))
        assertFalse(intro.contains("Off turns airplane mode"))
        assertFalse(containsText(activity.findViewById(android.R.id.content), "Wireless Shutdown"))
        assertNotEquals(
            activity.getString(R.string.privacy_state_off),
            activity.getString(R.string.privacy_state_unknown),
        )
        activity.finish()
    }

    @Test
    fun airplaneRowTurnsAirplaneOnWithoutSavingAShutdownRequest() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        val activity = Robolectric.buildActivity(PrivacyRadiosActivity::class.java).setup().get()

        airplaneSwitch(activity).isChecked = true

        assertEquals(1, Settings.Global.getInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON))
        assertFalse(SettingsManager(activity).wirelessShutdownRequested)
        activity.finish()
    }

    @Test
    fun airplaneStaysOffWhenSecureSettingsAreNotGranted() {
        val app = RuntimeEnvironment.getApplication()
        val controller = PrivacySettingsController(app)

        assertFalse(controller.canWriteSecureSettings())
        assertFalse(controller.enableAirplaneIfPermitted())
        assertEquals(0, Settings.Global.getInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON))
    }

    @Test
    fun mobileDataOpensTheInternetPanelInsteadOfTheCarrierPage() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_TELEPHONY, true)
        val controller = PrivacySettingsController(app)
        val requestOn = controller.linkState(PrivacySettingsController.Radio.MOBILE_DATA) !=
            WirelessShutdown.LinkState.ON
        val plan = controller.plan(PrivacySettingsController.Radio.MOBILE_DATA, requestOn)

        assertTrue(plan is PrivacySettingsController.Plan.Open)
        val intents = (plan as PrivacySettingsController.Plan.Open).intents
        assertEquals("android.settings.panel.action.INTERNET_CONNECTIVITY", intents.first().action)
        assertNotEquals(Settings.ACTION_DATA_ROAMING_SETTINGS, intents.first().action)
        assertNotEquals(Settings.ACTION_NETWORK_OPERATOR_SETTINGS, intents.first().action)
    }

    private fun containsText(view: android.view.View, text: String): Boolean {
        if (view is TextView && view.text?.toString()?.contains(text) == true) return true
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                if (containsText(view.getChildAt(index), text)) return true
            }
        }
        return false
    }

    private fun airplaneSwitch(activity: PrivacyRadiosActivity): SwitchMaterial {
        val holder = activity.findViewById<ViewGroup>(R.id.radio_holder)
        val row = holder.getChildAt(0) as ViewGroup
        return findSwitch(row)
    }

    private fun findSwitch(view: android.view.View): SwitchMaterial {
        if (view is SwitchMaterial) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                val child = view.getChildAt(index)
                if (child is SwitchMaterial) return child
                if (child is ViewGroup) {
                    val nested = runCatching { findSwitch(child) }.getOrNull()
                    if (nested != null) return nested
                }
            }
        }
        error("Airplane switch was not found")
    }
}
