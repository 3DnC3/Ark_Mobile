package com.example.arkmobile

import com.example.arkmobile.map.MapMemoryPin
import com.example.arkmobile.map.MapMemoryRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapMemoryTest {

    @Test
    fun mapMemoryPinDataModelHoldsRequiredFields() {
        val tapPin = MapMemoryPin(
            id = "pin-101",
            latitude = 39.0458,
            longitude = -76.6413,
            title = "Annapolis Harbor",
            notes = "Checked dock conditions",
            source = MapMemoryPin.SOURCE_MAP_TAP,
        )

        assertEquals("pin-101", tapPin.id)
        assertEquals(39.0458, tapPin.latitude, 0.0001)
        assertEquals(-76.6413, tapPin.longitude, 0.0001)
        assertEquals("Annapolis Harbor", tapPin.title)
        assertEquals("Checked dock conditions", tapPin.notes)
        assertEquals(MapMemoryPin.SOURCE_MAP_TAP, tapPin.source)
        assertNull(tapPin.accuracyMeters)

        val gpsPin = MapMemoryPin(
            id = "pin-102",
            latitude = 39.2904,
            longitude = -76.6122,
            title = "Baltimore Port",
            notes = "GPS fix near terminal",
            source = MapMemoryPin.SOURCE_GPS,
            accuracyMeters = 4.5f,
            regionId = "US-MD",
        )

        assertEquals(MapMemoryPin.SOURCE_GPS, gpsPin.source)
        assertEquals(4.5f, gpsPin.accuracyMeters)
        assertEquals("US-MD", gpsPin.regionId)
    }

    @Test
    fun pinFilteringAndSearchMatchesTitleAndNotes() {
        val pins = listOf(
            MapMemoryPin("1", 39.0, -76.0, "Supply Depot", "Water and food stock"),
            MapMemoryPin("2", 39.1, -76.1, "Observation Post", "High ground overlooking river"),
            MapMemoryPin("3", 39.2, -76.2, "Radio Tower", "Substation nearby"),
        )

        val searchSupply = pins.filter { it.title.contains("Supply", ignoreCase = true) || it.notes.contains("Supply", ignoreCase = true) }
        assertEquals(1, searchSupply.size)
        assertEquals("Supply Depot", searchSupply[0].title)

        val searchRiver = pins.filter { it.title.contains("river", ignoreCase = true) || it.notes.contains("river", ignoreCase = true) }
        assertEquals(1, searchRiver.size)
        assertEquals("Observation Post", searchRiver[0].title)
    }

    @Test
    fun searchPatternEscapesLikeWildcards() {
        assertEquals("%100\\%%", MapMemoryRepository.likePattern("100%"))
        assertEquals("%a\\_b%", MapMemoryRepository.likePattern("a_b"))
    }
}
