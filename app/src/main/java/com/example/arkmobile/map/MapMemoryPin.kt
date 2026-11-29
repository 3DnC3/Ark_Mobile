package com.example.arkmobile.map

/**
 * Data model for a saved Map Memory location pin.
 * Persists independently of downloaded map packages and file lifecycles.
 */
data class MapMemoryPin(
    val id: String,
    val latitude: Double,
    val longitude: Double,
    val title: String,
    val notes: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    val source: String = SOURCE_MAP_TAP,
    val accuracyMeters: Float? = null,
    val regionId: String? = null,
) {
    companion object {
        const val SOURCE_MAP_TAP = "MAP_TAP"
        const val SOURCE_GPS = "GPS"
    }
}
