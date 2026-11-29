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
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat

/**
 * Reads radios and asks the system to change them.
 *
 * A normal install cannot silently switch Wi-Fi, Bluetooth, NFC, location,
 * mobile data, or airplane mode. Airplane mode is written only when
 * WRITE_SECURE_SETTINGS is already granted. Every other change is an intent
 * the activity shows to the user.
 *
 * Turning the master switch off does not restore a previous radio state.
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
                if (canWriteSecureSettings()) {
                    Plan.WriteAirplane(enabled, intents, R.string.privacy_airplane_explain)
                } else {
                    Plan.Open(intents, R.string.privacy_airplane_explain)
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
            } catch (_: SecurityException) {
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
            Radio.MOBILE_DATA -> features.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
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

    private fun mobileDataEnabled(): Boolean? {
        return try {
            Settings.Global.getInt(context.contentResolver, MOBILE_DATA) == 1
        } catch (_: Settings.SettingNotFoundException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    private fun airplaneIntents(): List<Intent> {
        val intents = mutableListOf(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            intents += Intent(PANEL_INTERNET)
        }
        return intents
    }

    private fun wifiIntents(): List<Intent> {
        val intents = mutableListOf<Intent>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            intents += Intent(PANEL_WIFI)
        }
        intents += Intent(Settings.ACTION_WIFI_SETTINGS)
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
        if (bluetoothConnectGranted()) {
            val action = if (enabled) {
                BluetoothAdapter.ACTION_REQUEST_ENABLE
            } else {
                ACTION_REQUEST_DISABLE
            }
            intents += Intent(action)
        }
        intents += Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
        return intents
    }

    private fun mobileIntents(): List<Intent> {
        return listOf(
            Intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS),
            Intent(Settings.ACTION_DATA_ROAMING_SETTINGS),
        )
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
        private const val ACTION_REQUEST_DISABLE = "android.bluetooth.adapter.action.REQUEST_DISABLE"
        private const val MOBILE_DATA = "mobile_data"

        /** Radios that are on, or whose state cannot be read. Radios already off are left out. */
        fun radiosToTurnOff(states: Map<Radio, Boolean?>): List<Radio> {
            return Radio.entries.mapNotNull { radio ->
                if (radio !in states || states[radio] == false) null else radio
            }
        }
    }
}
