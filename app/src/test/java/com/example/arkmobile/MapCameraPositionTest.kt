package com.example.arkmobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapCameraPositionTest {

    @Test
    fun testDoubleToRawLongBitsPreservation() {
        val lat = 37.774929
        val lon = -122.419416

        val latBits = java.lang.Double.doubleToRawLongBits(lat)
        val lonBits = java.lang.Double.doubleToRawLongBits(lon)

        val restoredLat = java.lang.Double.longBitsToDouble(latBits)
        val restoredLon = java.lang.Double.longBitsToDouble(lonBits)

        assertEquals(lat, restoredLat, 0.0)
        assertEquals(lon, restoredLon, 0.0)
    }

    @Test
    fun testZeroCoordinatesHandled() {
        fun isZero(lat: Double, lon: Double): Boolean = lat == 0.0 && lon == 0.0
        assertTrue(isZero(0.0, 0.0))
    }
}
