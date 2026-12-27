package com.example.arkmobile.storage

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.SettingsManager
import java.io.File

data class DownloadPrecheckResult(
    val allowed: Boolean,
    val failureReason: String? = null,
)

object DownloadPrecheck {

    fun checkDownloadAllowed(
        context: Context,
        requiredBytes: Long = 0L,
        targetDir: File? = null,
    ): DownloadPrecheckResult {
        val appCtx = context.applicationContext
        val settings = SettingsManager(appCtx)

        // 1. Network check
        val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val network = cm?.activeNetwork
        val caps = network?.let { cm.getNetworkCapabilities(it) }

        if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return DownloadPrecheckResult(false, "No active internet connection available.")
        }

        val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val isCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)

        if (settings.downloadWifiOnly && !isWifi) {
            return DownloadPrecheckResult(false, "Downloads are configured for Wi-Fi only. Connect to Wi-Fi or change download preferences.")
        }

        // 2. Power / Charging check
        if (settings.downloadOnlyWhileCharging) {
            val batteryStatus: Intent? = IntentFilter(Intent.ACTION_BATTERY_CHANGED).let { filter ->
                appCtx.registerReceiver(null, filter)
            }
            val status = batteryStatus?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL

            if (!isCharging) {
                return DownloadPrecheckResult(false, "Downloads are configured to run only while charging. Connect your charger or change download preferences.")
            }
        }

        // 3. Storage check
        val dir = targetDir ?: LibraryStorageManager(appCtx).libraryDir
        val capacity = StorageCapacity.forDirectory(dir)
        if (capacity != null) {
            val minReserveBytes = settings.minFreeStorageMb * 1024L * 1024L
            val availableAfterDownload = capacity.availableBytes - requiredBytes

            if (availableAfterDownload < minReserveBytes || capacity.belowReserve) {
                val formattedReserve = ArkStorageCalculator.formatBytes(minReserveBytes)
                return DownloadPrecheckResult(
                    false,
                    "Insufficient storage: proceeding would drop free storage below your configured $formattedReserve reserve."
                )
            }
        }

        return DownloadPrecheckResult(true)
    }
}
