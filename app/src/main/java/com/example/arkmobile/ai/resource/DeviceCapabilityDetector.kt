package com.example.arkmobile.ai.resource

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.storage.StorageCapacity

/**
 * Static device capabilities (detect once, cache logically by caller) and
 * dynamic resource snapshots. GPU/NPU are reported as discoverable only:
 * an advertised accelerator is not proof the installed LiteRT-LM build can
 * use it, so backend selection stays CPU unless a runtime probe verifies
 * otherwise (see audit report).
 */
data class DeviceCapabilities(
    val totalRamBytes: Long,
    val cpuCores: Int,
    val abis: List<String>,
    val sdkInt: Int,
    val manufacturer: String,
    val model: String,
    val glEsVersion: String,
    /** Backends the runtime may use without further verification. */
    val verifiedBackends: List<String>,
)

object DeviceCapabilityDetector {

    fun capabilities(context: Context): DeviceCapabilities {
        val appContext = context.applicationContext
        val activityManager = appContext.getSystemService(ActivityManager::class.java)
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memoryInfo)
        val glVersion = runCatching {
            activityManager?.deviceConfigurationInfo?.glEsVersion.orEmpty()
        }.getOrDefault("")
        return DeviceCapabilities(
            totalRamBytes = memoryInfo.totalMem,
            cpuCores = Runtime.getRuntime().availableProcessors(),
            abis = Build.SUPPORTED_ABIS.toList(),
            sdkInt = Build.VERSION.SDK_INT,
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            glEsVersion = glVersion,
            // CPU is the only backend verified with the pinned LiteRT-LM build.
            verifiedBackends = listOf("CPU"),
        )
    }

    fun snapshot(context: Context): ResourceSnapshot {
        val appContext = context.applicationContext
        val activityManager = appContext.getSystemService(ActivityManager::class.java)
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memoryInfo)

        val battery = readBattery(appContext)
        val powerManager = appContext.getSystemService(PowerManager::class.java)
        val thermalStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { powerManager?.currentThermalStatus ?: 0 }.getOrDefault(0)
        } else {
            0
        }
        val storage = runCatching {
            StorageCapacity.forDirectory(LibraryStorageManager(appContext).libraryDir)
        }.getOrNull()
        val appPss = runCatching {
            val debugInfo = Debug.MemoryInfo()
            Debug.getMemoryInfo(debugInfo)
            debugInfo.getMemoryStat("summary.pss")?.toLongOrNull()?.let { it * 1024L } ?: -1L
        }.getOrDefault(-1L)

        return ResourceSnapshot(
            totalRamBytes = memoryInfo.totalMem,
            availableRamBytes = memoryInfo.availMem,
            lowMemory = memoryInfo.lowMemory,
            appPssBytes = appPss,
            batteryPercent = battery.percent,
            charging = battery.charging,
            powerSaveMode = powerManager?.isPowerSaveMode == true,
            thermalStatus = thermalStatus,
            storageAvailableBytes = storage?.availableBytes ?: -1L,
            storageTotalBytes = storage?.totalBytes ?: -1L,
            abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            cpuCores = Runtime.getRuntime().availableProcessors(),
            glEsVersion = runCatching {
                activityManager?.deviceConfigurationInfo?.glEsVersion.orEmpty()
            }.getOrDefault(""),
        )
    }

    private data class BatteryReading(val percent: Int, val charging: Boolean)

    private fun readBattery(context: Context): BatteryReading {
        val intent: Intent? = context.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
        )
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val percent = if (level >= 0 && scale > 0) {
            (level * 100 / scale).coerceIn(0, 100)
        } else {
            -1
        }
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return BatteryReading(percent, charging)
    }
}
