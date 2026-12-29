package com.example.arkmobile

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat

/**
 * Reads a location fix ARK already has. Display settings never request a new one.
 */
object DisplayLocation {

    data class Fix(val latitude: Double, val longitude: Double)

    fun lastFix(context: Context): Fix? {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return null
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        val names = runCatching { manager.allProviders }.getOrDefault(emptyList())
        var best: Location? = null
        for (name in names) {
            val fix = runCatching { manager.getLastKnownLocation(name) }.getOrNull() ?: continue
            if (best == null || fix.time > best.time) best = fix
        }
        val found = best ?: return null
        if (found.latitude !in -90.0..90.0 || found.longitude !in -180.0..180.0) return null
        return Fix(found.latitude, found.longitude)
    }
}
