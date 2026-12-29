package com.example.arkmobile

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.Build
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat

/**
 * Reads radios and asks Android to change them where a normal app is allowed to.
 *
 * A normal install cannot silently switch these services:
 * - Airplane Mode is written only when WRITE_SECURE_SETTINGS is already granted
 *   (adb or a privileged install). It is not a runtime permission, and this
 *   controller never requests it.
 * - Wi-Fi: WifiManager.setWifiEnabled is a no-op for apps targeting API 29+.
 * - Bluetooth: BluetoothAdapter.enable and disable do not work for apps
 *   targeting API 33+. Turning Bluetooth off opens system settings. Turning it
 *   on can show the public system prompt.
 * - NFC: NfcAdapter.enable and disable require a privileged signature permission.
 * - Location mode requires WRITE_SECURE_SETTINGS. Location is receive-only.
 * - Mobile data: TelephonyManager.setDataEnabled requires MODIFY_PHONE_STATE,
 *   which is signature-or-privileged, or carrier privileges. It cannot be
 *   granted by a runtime request. This app does not declare it, does not call
 *   setDataEnabled, and has no device-owner or device-admin integration.
 *
 * There is no device-owner, device-admin, or root path. Those are not required
 * for a normal install. Where a direct change is not allowed, the plan is an
 * intent the activity shows once.
 */
class PrivacySettingsController(private val context: Context) {

    enum class Radio {
        AIRPLANE,
        WIFI,
        BLUETOOTH,
        NFC,
        LOCATION,
        MOBILE_DATA,
    }

    sealed class Plan {
        data object AlreadySet : Plan()
        data object Unavailable : Plan()
        data class WriteAirplane(
            val enabled: Boolean,
            val fallback: List<Intent>,
            @StringRes val message: Int,
        ) : Plan()
        data class Open(val intents: List<Intent>, @StringRes val message: Int) : Plan()
    }

    fun visibleRadios(): List<Radio> = Radio.entries.filter { isAvailable(it) }

    fun snapshot(): Map<Radio, WirelessShutdown.LinkState> {
        return visibleRadios().associateWith { linkState(it) }
    }

    fun linkState(radio: Radio): WirelessShutdown.LinkState {
        val enabled = isEnabled(radio) ?: return WirelessShutdown.LinkState.UNKNOWN
        return if (enabled) WirelessShutdown.LinkState.ON else WirelessShutdown.LinkState.OFF
    }

    /** True when that radio is on. Null when the device has it but the state cannot be read. */
    fun isEnabled(radio: Radio): Boolean? {
        if (!isAvailable(radio)) return null
        return try {
            when (radio) {
                Radio.AIRPLANE -> airplaneEnabled()
                Radio.WIFI -> wifiEnabled()
                Radio.BLUETOOTH -> bluetoothEnabled()
                Radio.NFC -> nfcEnabled()
                Radio.LOCATION -> locationEnabled()
                Radio.MOBILE_DATA -> mobileDataEnabled()
            }
        } catch (_: SecurityException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    fun plan(radio: Radio, enabled: Boolean): Plan {
        if (!isAvailable(radio)) return Plan.Unavailable
        val current = isEnabled(radio)
        if (current == enabled) return Plan.AlreadySet
        return when (radio) {
            Radio.AIRPLANE -> {
                val intents = airplaneIntents()
                val message = if (enabled) {
                    R.string.privacy_airplane_explain_on
                } else {
                    R.string.privacy_airplane_explain_off
                }
                if (canWriteSecureSettings()) {
                    Plan.WriteAirplane(enabled, intents, message)
                } else {
                    Plan.Open(intents, message)
                }
            }
            Radio.WIFI -> Plan.Open(wifiIntents(), R.string.privacy_wifi_explain)
            Radio.BLUETOOTH -> Plan.Open(bluetoothIntents(enabled), R.string.privacy_bluetooth_explain)
            Radio.NFC -> Plan.Open(nfcIntents(), R.string.privacy_nfc_explain)
            Radio.LOCATION -> Plan.Open(
                listOf(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)),
                R.string.privacy_location_explain,
            )
            Radio.MOBILE_DATA -> Plan.Open(mobileIntents(), R.string.privacy_mobile_explain)
        }
    }

    /** One settings page for a Wireless Shutdown guide. Empty when nothing remains. */
    fun intentsFor(guide: WirelessShutdown.Guide): List<Intent> {
        return when (guide) {
            WirelessShutdown.Guide.NONE -> emptyList()
            WirelessShutdown.Guide.AIRPLANE -> airplaneIntents()
            WirelessShutdown.Guide.WIFI -> wifiIntents()
            WirelessShutdown.Guide.BLUETOOTH -> listOf(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            WirelessShutdown.Guide.NFC -> nfcIntents()
            WirelessShutdown.Guide.LOCATION -> listOf(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            WirelessShutdown.Guide.MOBILE -> mobileIntents()
            WirelessShutdown.Guide.WIRELESS -> listOf(
                Intent(Settings.ACTION_WIRELESS_SETTINGS),
                Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS),
            )
        }
    }

    /**
     * Turns Airplane Mode on when WRITE_SECURE_SETTINGS is already granted.
     * Returns whether a following read confirms it is on. Does nothing otherwise.
     */
    fun enableAirplaneIfPermitted(): Boolean {
        if (!canWriteSecureSettings()) return false
        return writeAirplane(enabled = true)
    }

    /** Writes airplane mode when WRITE_SECURE_SETTINGS is granted. Returns whether the setting stuck. */
    fun writeAirplane(enabled: Boolean): Boolean {
        if (!canWriteSecureSettings()) return false
        return try {
            val wrote = Settings.Global.putInt(
                context.contentResolver,
                Settings.Global.AIRPLANE_MODE_ON,
                if (enabled) 1 else 0,
            )
            if (!wrote) return false
            try {
                context.sendBroadcast(
                    Intent(Intent.ACTION_AIRPLANE_MODE_CHANGED).putExtra("state", enabled),
                )
            } catch (_: RuntimeException) {
                // The secure setting was written. This broadcast is limited to the system.
            }
            airplaneEnabled() == enabled
        } catch (_: SecurityException) {
            false
        }
    }

    fun canWriteSecureSettings(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_SECURE_SETTINGS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun needsBluetoothConnectPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 31 || !isAvailable(Radio.BLUETOOTH)) return false
        return !bluetoothConnectGranted()
    }

    private fun isAvailable(radio: Radio): Boolean {
        val features = context.packageManager
        return when (radio) {
            Radio.AIRPLANE -> true
            Radio.WIFI -> features.hasSystemFeature(PackageManager.FEATURE_WIFI) && wifiManager() != null
            Radio.BLUETOOTH ->
                features.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH) && bluetoothAdapter() != null
            Radio.NFC -> nfcAdapter() != null
            Radio.LOCATION ->
                features.hasSystemFeature(PackageManager.FEATURE_LOCATION) ||
                    features.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS) ||
                    features.hasSystemFeature(PackageManager.FEATURE_LOCATION_NETWORK)
            Radio.MOBILE_DATA ->
                features.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) ||
                    features.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_DATA)
        }
    }

    private fun airplaneEnabled(): Boolean {
        return Settings.Global.getInt(
            context.contentResolver,
            Settings.Global.AIRPLANE_MODE_ON,
            0,
        ) == 1
    }

    private fun wifiEnabled(): Boolean? {
        val manager = wifiManager() ?: return null
        return try {
            @Suppress("DEPRECATION")
            manager.isWifiEnabled
        } catch (_: SecurityException) {
            null
        }
    }

    private fun bluetoothEnabled(): Boolean? {
        val adapter = bluetoothAdapter() ?: return null
        if (Build.VERSION.SDK_INT >= 31 && !bluetoothConnectGranted()) return null
        return try {
            adapter.isEnabled
        } catch (_: SecurityException) {
            null
        }
    }

    private fun nfcEnabled(): Boolean? {
        val adapter = nfcAdapter() ?: return null
        return try {
            adapter.isEnabled
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun locationEnabled(): Boolean? {
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                manager.isLocationEnabled
            } else {
                @Suppress("DEPRECATION")
                Settings.Secure.getInt(
                    context.contentResolver,
                    Settings.Secure.LOCATION_MODE,
                    Settings.Secure.LOCATION_MODE_OFF,
                ) != Settings.Secure.LOCATION_MODE_OFF
            }
        } catch (_: SecurityException) {
            null
        }
    }

    /**
     * User mobile-data setting, not "is cellular currently connected".
     * Null when Android does not allow the read. A failure is not reported as off.
     * API 29+ uses TelephonyManager.isDataEnabled (ACCESS_NETWORK_STATE).
     * Older releases fall back to the legacy global setting when that call is denied.
     */
    private fun mobileDataEnabled(): Boolean? {
        val telephony = context.getSystemService(TelephonyManager::class.java)
        if (telephony != null) {
            try {
                return telephony.isDataEnabled
            } catch (_: SecurityException) {
                if (Build.VERSION.SDK_INT >= 29) return null
            } catch (_: UnsupportedOperationException) {
                return null
            }
        }
        if (Build.VERSION.SDK_INT >= 29) return null
        return legacyMobileDataSetting()
    }

    private fun legacyMobileDataSetting(): Boolean? {
        val resolver = context.contentResolver
        val subId = SubscriptionManager.getDefaultDataSubscriptionId()
        val keys = if (subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            listOf("mobile_data$subId", MOBILE_DATA)
        } else {
            listOf(MOBILE_DATA)
        }
        for (key in keys) {
            try {
                return Settings.Global.getInt(resolver, key) == 1
            } catch (_: Settings.SettingNotFoundException) {
                continue
            } catch (_: SecurityException) {
                return null
            }
        }
        return null
    }

    private fun airplaneIntents(): List<Intent> {
        return listOf(
            Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS),
            Intent(Settings.ACTION_WIRELESS_SETTINGS),
        )
    }

    private fun wifiIntents(): List<Intent> {
        val intents = mutableListOf<Intent>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            intents += Intent(PANEL_WIFI)
        }
        intents += Intent(Settings.ACTION_WIFI_SETTINGS)
        intents += Intent(Settings.ACTION_WIRELESS_SETTINGS)
        return intents
    }

    private fun nfcIntents(): List<Intent> {
        val intents = mutableListOf<Intent>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            intents += Intent(PANEL_NFC)
        }
        intents += Intent(Settings.ACTION_NFC_SETTINGS)
        return intents
    }

    private fun bluetoothIntents(enabled: Boolean): List<Intent> {
        val intents = mutableListOf<Intent>()
        if (enabled && bluetoothConnectGranted()) {
            intents += Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
        }
        intents += Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
        return intents
    }

    private fun mobileIntents(): List<Intent> {
        val intents = mutableListOf<Intent>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            intents += Intent(PANEL_INTERNET)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            intents += Intent(Settings.ACTION_DATA_USAGE_SETTINGS)
        }
        intents += Intent(Settings.ACTION_WIRELESS_SETTINGS)
        intents += Intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS)
        return intents
    }

    private fun wifiManager(): WifiManager? {
        return context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    }

    private fun bluetoothAdapter(): BluetoothAdapter? {
        val manager = context.getSystemService(BluetoothManager::class.java) ?: return null
        return manager.adapter
    }

    private fun nfcAdapter(): NfcAdapter? {
        return try {
            NfcAdapter.getDefaultAdapter(context)
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun bluetoothConnectGranted(): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT,
        ) == PackageManager.PERMISSION_GRANTED
    }

    companion object {
        /** Same actions as Settings.Panel. The panel class is absent before API 29. */
        private const val PANEL_WIFI = "android.settings.panel.action.WIFI"
        private const val PANEL_NFC = "android.settings.panel.action.NFC"
        private const val PANEL_INTERNET = "android.settings.panel.action.INTERNET_CONNECTIVITY"
        private const val MOBILE_DATA = "mobile_data"
    }
}
