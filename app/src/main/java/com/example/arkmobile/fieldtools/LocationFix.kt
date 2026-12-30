package com.example.arkmobile.fieldtools

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper

data class GeoFix(val latitude: Double, val longitude: Double, val timeMillis: Long)

class LocationFix(private val context: Context) {
    private val manager = context.getSystemService(LocationManager::class.java)

    fun servicesOn(): Boolean {
        val location = manager ?: return false
        return listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).any {
            runCatching { location.isProviderEnabled(it) }.getOrDefault(false)
        }
    }

    @SuppressLint("MissingPermission")
    fun lastKnown(): GeoFix? {
        val location = manager ?: return null
        val fixes = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).mapNotNull {
            runCatching { location.getLastKnownLocation(it) }.getOrNull()
        }
        val best = fixes.maxByOrNull { it.time } ?: return null
        return best.toFix()
    }

    /**
     * One location update. Caller must already hold location permission.
     * [onResult] runs on the main thread. Null means no fix.
     */
    @SuppressLint("MissingPermission")
    fun request(onResult: (GeoFix?) -> Unit) {
        val location = manager
        if (location == null || !servicesOn()) {
            onResult(null)
            return
        }
        val provider = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).firstOrNull {
            runCatching { location.isProviderEnabled(it) }.getOrDefault(false)
        }
        if (provider == null) {
            onResult(null)
            return
        }
        val listener = object : LocationListener {
            override fun onLocationChanged(fix: Location) {
                location.removeUpdates(this)
                onResult(fix.toFix())
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) {
                location.removeUpdates(this)
                onResult(lastKnown())
            }
        }
        runCatching {
            location.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
        }.onFailure {
            onResult(null)
        }
    }

    private fun Location.toFix() = GeoFix(latitude, longitude, time)
}
